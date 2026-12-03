#include "kni-pcap.h"

#include <errno.h>
#include <limits.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#define KNI_PCAP_QUEUE_CAPACITY 256U
#define KNI_PCAP_QUEUE_MAX_BYTES (2U * 1024U * 1024U)
#define KNI_PCAP_MAX_PACKET_BYTES 65535U
#define KNI_PCAP_HEADER_BYTES 24U
#define KNI_PCAP_RECORD_HEADER_BYTES 16U
#define KNI_PCAP_LINKTYPE_RAW 101U

typedef struct {
    uint8_t *data;
    uint32_t length;
    uint32_t seconds;
    uint32_t microseconds;
} KniPcapItem;

static pthread_mutex_t pcap_mutex = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t pcap_condition = PTHREAD_COND_INITIALIZER;
static KniPcapItem pcap_queue[KNI_PCAP_QUEUE_CAPACITY];
static size_t pcap_head;
static size_t pcap_tail;
static size_t pcap_count;
static size_t pcap_queued_bytes;
static char pcap_configured_path[1024];
static uint64_t pcap_max_file_bytes;
static uint64_t pcap_file_bytes;
static uint64_t pcap_packets_written;
static uint64_t pcap_packet_bytes_written;
static uint64_t pcap_packets_dropped;
static int pcap_running;
static int pcap_stopping;
static int pcap_thread_created;
static int pcap_file_full;
static int pcap_last_error;
static FILE *pcap_file;
static pthread_t pcap_thread;

static void
write_le16 (uint8_t *out, uint16_t value)
{
    out[0] = (uint8_t)(value & 0xff);
    out[1] = (uint8_t)((value >> 8) & 0xff);
}

static void
write_le32 (uint8_t *out, uint32_t value)
{
    out[0] = (uint8_t)(value & 0xff);
    out[1] = (uint8_t)((value >> 8) & 0xff);
    out[2] = (uint8_t)((value >> 16) & 0xff);
    out[3] = (uint8_t)((value >> 24) & 0xff);
}

static int
write_global_header (FILE *file)
{
    uint8_t header[KNI_PCAP_HEADER_BYTES] = { 0 };

    /* Little-endian classic PCAP, version 2.4, raw IPv4/IPv6 link type. */
    header[0] = 0xd4;
    header[1] = 0xc3;
    header[2] = 0xb2;
    header[3] = 0xa1;
    write_le16 (&header[4], 2);
    write_le16 (&header[6], 4);
    write_le32 (&header[16], KNI_PCAP_MAX_PACKET_BYTES);
    write_le32 (&header[20], KNI_PCAP_LINKTYPE_RAW);

    if (fwrite (header, 1, sizeof (header), file) != sizeof (header))
        return -1;

    return fflush (file) == 0 ? 0 : -1;
}

static int
write_packet (FILE *file, const KniPcapItem *item)
{
    uint8_t record[KNI_PCAP_RECORD_HEADER_BYTES];

    write_le32 (&record[0], item->seconds);
    write_le32 (&record[4], item->microseconds);
    write_le32 (&record[8], item->length);
    write_le32 (&record[12], item->length);

    if (fwrite (record, 1, sizeof (record), file) != sizeof (record))
        return -1;
    if (fwrite (item->data, 1, item->length, file) != item->length)
        return -1;

    return 0;
}

static void *
pcap_writer_main (void *unused)
{
    (void)unused;

    for (;;) {
        KniPcapItem item = { 0 };
        int have_item = 0;
        int should_exit = 0;

        pthread_mutex_lock (&pcap_mutex);
        while (pcap_count == 0 && !pcap_stopping)
            pthread_cond_wait (&pcap_condition, &pcap_mutex);

        if (pcap_count == 0 && pcap_stopping) {
            should_exit = 1;
        } else if (pcap_count > 0) {
            item = pcap_queue[pcap_head];
            memset (&pcap_queue[pcap_head], 0, sizeof (pcap_queue[pcap_head]));
            pcap_head = (pcap_head + 1U) % KNI_PCAP_QUEUE_CAPACITY;
            pcap_count--;
            pcap_queued_bytes -= item.length;
            have_item = 1;
        }
        pthread_mutex_unlock (&pcap_mutex);

        if (should_exit)
            break;
        if (!have_item)
            continue;

        pthread_mutex_lock (&pcap_mutex);
        int over_limit = pcap_file_full ||
            (pcap_file_bytes + KNI_PCAP_RECORD_HEADER_BYTES + item.length >
             pcap_max_file_bytes);
        pthread_mutex_unlock (&pcap_mutex);

        if (over_limit) {
            pthread_mutex_lock (&pcap_mutex);
            pcap_file_full = 1;
            pcap_packets_dropped++;
            pthread_mutex_unlock (&pcap_mutex);
            free (item.data);
            continue;
        }

        if (write_packet (pcap_file, &item) < 0) {
            int error = errno ? errno : EIO;
            pthread_mutex_lock (&pcap_mutex);
            pcap_last_error = error;
            pcap_file_full = 1;
            pcap_packets_dropped++;
            pthread_mutex_unlock (&pcap_mutex);
            free (item.data);
            continue;
        }

        pthread_mutex_lock (&pcap_mutex);
        pcap_file_bytes += KNI_PCAP_RECORD_HEADER_BYTES + item.length;
        pcap_packets_written++;
        pcap_packet_bytes_written += item.length;
        pthread_mutex_unlock (&pcap_mutex);
        free (item.data);
    }

    if (pcap_file) {
        if (fflush (pcap_file) != 0) {
            pthread_mutex_lock (&pcap_mutex);
            if (!pcap_last_error)
                pcap_last_error = errno ? errno : EIO;
            pthread_mutex_unlock (&pcap_mutex);
        }
        (void)fsync (fileno (pcap_file));
        fclose (pcap_file);
        pcap_file = NULL;
    }

    pthread_mutex_lock (&pcap_mutex);
    pcap_running = 0;
    pthread_mutex_unlock (&pcap_mutex);
    return NULL;
}

int
kni_pcap_configure (const char *path, uint64_t max_file_bytes)
{
    size_t length = path ? strlen (path) : 0;

    if (length >= sizeof (pcap_configured_path)) {
        errno = ENAMETOOLONG;
        return -1;
    }
    if (length && max_file_bytes < KNI_PCAP_HEADER_BYTES) {
        errno = EINVAL;
        return -1;
    }

    pthread_mutex_lock (&pcap_mutex);
    if (pcap_thread_created || pcap_running) {
        pthread_mutex_unlock (&pcap_mutex);
        errno = EBUSY;
        return -1;
    }

    memset (pcap_configured_path, 0, sizeof (pcap_configured_path));
    if (length)
        memcpy (pcap_configured_path, path, length);
    pcap_max_file_bytes = length ? max_file_bytes : 0;
    pcap_file_full = 0;
    pcap_last_error = 0;
    pthread_mutex_unlock (&pcap_mutex);
    return 0;
}

int
kni_pcap_start (void)
{
    int result;

    pthread_mutex_lock (&pcap_mutex);
    if (pcap_thread_created || pcap_running) {
        pthread_mutex_unlock (&pcap_mutex);
        errno = EBUSY;
        return -1;
    }
    if (!pcap_configured_path[0]) {
        pthread_mutex_unlock (&pcap_mutex);
        return 0;
    }

    pcap_file = fopen (pcap_configured_path, "wb");
    if (!pcap_file) {
        pcap_last_error = errno ? errno : EIO;
        pthread_mutex_unlock (&pcap_mutex);
        return -1;
    }

    if (write_global_header (pcap_file) < 0) {
        pcap_last_error = errno ? errno : EIO;
        fclose (pcap_file);
        pcap_file = NULL;
        pthread_mutex_unlock (&pcap_mutex);
        return -1;
    }

    pcap_head = 0;
    pcap_tail = 0;
    pcap_count = 0;
    pcap_queued_bytes = 0;
    pcap_file_bytes = KNI_PCAP_HEADER_BYTES;
    pcap_packets_written = 0;
    pcap_packet_bytes_written = 0;
    pcap_packets_dropped = 0;
    pcap_stopping = 0;
    pcap_file_full = 0;
    pcap_last_error = 0;
    pcap_running = 1;

    result = pthread_create (&pcap_thread, NULL, pcap_writer_main, NULL);
    if (result != 0) {
        pcap_running = 0;
        pcap_last_error = result;
        fclose (pcap_file);
        pcap_file = NULL;
        pthread_mutex_unlock (&pcap_mutex);
        errno = result;
        return -1;
    }

    pcap_thread_created = 1;
    pthread_mutex_unlock (&pcap_mutex);
    return 0;
}

int
kni_pcap_is_running (void)
{
    int running;
    pthread_mutex_lock (&pcap_mutex);
    running = pcap_running && !pcap_stopping && !pcap_file_full;
    pthread_mutex_unlock (&pcap_mutex);
    return running;
}

int
kni_pcap_submit_owned (uint8_t *packet, uint32_t length)
{
    struct timespec now;
    KniPcapItem *item;

    if (!packet)
        return -1;

    if (!length || length > KNI_PCAP_MAX_PACKET_BYTES) {
        pthread_mutex_lock (&pcap_mutex);
        if (pcap_running)
            pcap_packets_dropped++;
        pthread_mutex_unlock (&pcap_mutex);
        free (packet);
        return -1;
    }

    clock_gettime (CLOCK_REALTIME, &now);
    pthread_mutex_lock (&pcap_mutex);

    if (!pcap_running || pcap_stopping || pcap_file_full ||
        (pcap_count >= KNI_PCAP_QUEUE_CAPACITY) ||
        (pcap_queued_bytes + length > KNI_PCAP_QUEUE_MAX_BYTES)) {
        if (pcap_running)
            pcap_packets_dropped++;
        pthread_mutex_unlock (&pcap_mutex);
        free (packet);
        return -1;
    }

    item = &pcap_queue[pcap_tail];
    item->data = packet;
    item->length = length;
    item->seconds = (uint32_t)now.tv_sec;
    item->microseconds = (uint32_t)(now.tv_nsec / 1000L);
    pcap_tail = (pcap_tail + 1U) % KNI_PCAP_QUEUE_CAPACITY;
    pcap_count++;
    pcap_queued_bytes += length;
    pthread_cond_signal (&pcap_condition);
    pthread_mutex_unlock (&pcap_mutex);
    return 0;
}

void
kni_pcap_note_drop (void)
{
    pthread_mutex_lock (&pcap_mutex);
    if (pcap_running)
        pcap_packets_dropped++;
    pthread_mutex_unlock (&pcap_mutex);
}

void
kni_pcap_stop (void)
{
    int join_thread;

    pthread_mutex_lock (&pcap_mutex);
    join_thread = pcap_thread_created;
    if (join_thread) {
        pcap_stopping = 1;
        pthread_cond_broadcast (&pcap_condition);
    }
    pthread_mutex_unlock (&pcap_mutex);

    if (join_thread)
        pthread_join (pcap_thread, NULL);

    pthread_mutex_lock (&pcap_mutex);
    if (join_thread)
        pcap_thread_created = 0;
    pcap_running = 0;
    pcap_stopping = 0;
    pthread_mutex_unlock (&pcap_mutex);
}

void
kni_pcap_get_stats (uint64_t *packets_written,
                    uint64_t *packet_bytes_written,
                    uint64_t *packets_dropped,
                    int *active,
                    int *file_full,
                    int *last_error)
{
    pthread_mutex_lock (&pcap_mutex);
    if (packets_written)
        *packets_written = pcap_packets_written;
    if (packet_bytes_written)
        *packet_bytes_written = pcap_packet_bytes_written;
    if (packets_dropped)
        *packets_dropped = pcap_packets_dropped;
    if (active)
        *active = pcap_running;
    if (file_full)
        *file_full = pcap_file_full;
    if (last_error)
        *last_error = pcap_last_error;
    pthread_mutex_unlock (&pcap_mutex);
}
