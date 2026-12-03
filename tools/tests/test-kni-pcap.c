#include "kni-pcap.h"

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#define EXPECT(condition, message) do { \
    if (!(condition)) { \
        fprintf (stderr, "FAIL: %s\n", message); \
        return 1; \
    } \
} while (0)

static uint32_t
read_le32 (const uint8_t *data)
{
    return (uint32_t)data[0] |
           ((uint32_t)data[1] << 8) |
           ((uint32_t)data[2] << 16) |
           ((uint32_t)data[3] << 24);
}

int
main (void)
{
    char path[] = "/tmp/kni-pcap-test-XXXXXX";
    int fd = mkstemp (path);
    struct stat st;
    uint8_t file_data[256];
    FILE *file;
    uint64_t packets = 0, bytes = 0, dropped = 0;
    int active = 0, full = 0, error = 0;
    unsigned int i;

    EXPECT (fd >= 0, "mkstemp");
    close (fd);
    unlink (path);

    EXPECT (kni_pcap_configure (NULL, 0) == 0, "disable PCAP config");
    EXPECT (kni_pcap_start () == 0, "disabled PCAP start is a no-op");
    EXPECT (!kni_pcap_is_running (), "disabled PCAP remains inactive");
    kni_pcap_stop ();

    EXPECT (kni_pcap_configure (path, 132) == 0, "configure 132-byte cap");
    EXPECT (kni_pcap_start () == 0, "start native writer");
    EXPECT (kni_pcap_is_running (), "writer reports active");

    for (i = 0; i < 100; i++) {
        uint8_t *packet = malloc (20);
        EXPECT (packet != NULL, "allocate test packet");
        memset (packet, (int)(0x40U + i), 20);
        packet[0] = 0x45;
        packet[2] = 0;
        packet[3] = 20;
        int queued = kni_pcap_submit_owned (packet, 20);
        EXPECT (queued == 0 || queued == -1,
                "packet is queued or rejected at the enforced cap");
    }

    kni_pcap_stop ();
    kni_pcap_get_stats (&packets, &bytes, &dropped, &active, &full, &error);

    EXPECT (!active, "writer stopped");
    EXPECT (full, "maximum file size is enforced");
    EXPECT (error == 0, "no writer error");
    EXPECT (packets == 3, "exactly three packets fit the cap");
    EXPECT (bytes == 60, "packet byte counter");
    EXPECT (dropped >= 1, "over-limit packet is counted as dropped");

    EXPECT (stat (path, &st) == 0, "PCAP file exists");
    EXPECT (st.st_size == 132, "PCAP file is exactly capped");
    file = fopen (path, "rb");
    EXPECT (file != NULL, "open generated PCAP");
    EXPECT (fread (file_data, 1, sizeof (file_data), file) == 132,
            "read complete PCAP file");
    fclose (file);

    EXPECT (file_data[0] == 0xd4 && file_data[1] == 0xc3 &&
            file_data[2] == 0xb2 && file_data[3] == 0xa1,
            "classic PCAP little-endian magic");
    EXPECT (file_data[4] == 2 && file_data[6] == 4,
            "PCAP version 2.4");
    EXPECT (read_le32 (&file_data[16]) == 65535,
            "PCAP snapshot length");
    EXPECT (read_le32 (&file_data[20]) == 101,
            "DLT_RAW link type");
    EXPECT (read_le32 (&file_data[32]) == 20 &&
            read_le32 (&file_data[36]) == 20,
            "first record captured/original lengths");
    EXPECT (file_data[40] == 0x45,
            "raw IPv4 packet bytes are preserved");
    EXPECT (read_le32 (&file_data[68]) == 20,
            "second record exists at expected offset");
    EXPECT (read_le32 (&file_data[104]) == 20,
            "third record exists at expected offset");

    unlink (path);
    puts ("PASS: native PCAP format, raw payload preservation, async drain and file cap");
    return 0;
}
