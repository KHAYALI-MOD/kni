#ifndef KNI_PCAP_H
#define KNI_PCAP_H

#include <stdint.h>

int kni_pcap_configure(const char *path, uint64_t max_file_bytes);
int kni_pcap_start(void);
void kni_pcap_stop(void);
int kni_pcap_is_running(void);

/*
 * Transfers ownership of packet to the PCAP queue.
 * The function frees packet on both success and failure.
 */
int kni_pcap_submit_owned(uint8_t *packet, uint32_t length);
void kni_pcap_note_drop(void);

void kni_pcap_get_stats(uint64_t *packets_written,
                        uint64_t *packet_bytes_written,
                        uint64_t *packets_dropped,
                        int *active,
                        int *file_full,
                        int *last_error);

#endif
