#ifndef FT8U_H
#define FT8U_H

#include <stdint.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

#define FT8U_MAX_BYTES    143
#define FT8U_MAX_FRAMES   16
#define FT8U_FRAME_BYTES  9
#define FT8U_I3           6
#define FT8U_RX_QUEUE     32

enum {
    FT8U_OK            = 0,
    FT8U_ERR_EMPTY     = -1,
    FT8U_ERR_TOO_LONG  = -2,
    FT8U_ERR_NON_BMP   = -3,
    FT8U_ERR_NUL       = -4,
    FT8U_ERR_ARG       = -5
};

typedef struct {
    int   state;        /* 1 = complete, 2 = CRC error */
    int   freq;         /* audio Hz */
    int   snr;
    float dt;
    int   slot;         /* UTC slot = floor(utc_seconds / 15) */
    char  text[512];    /* UTF-8, NUL-terminated */
} ft8u_result_t;

/* UTF-8 -> frames; returns frame count (1..16) or a negative FT8U_ERR_*. */
int ft8u_pack(const uint8_t *utf8, int nbytes,
              uint8_t frames[FT8U_MAX_FRAMES][FT8U_FRAME_BYTES],
              uint8_t f2[FT8U_MAX_FRAMES]);

/* 1-based frame index -> 77 bits, MSB first (c77[0] is the first transmitted bit). */
void ft8u_frame_bits(const uint8_t frames[FT8U_MAX_FRAMES][FT8U_FRAME_BYTES],
                     const uint8_t f2[FT8U_MAX_FRAMES],
                     int idx, uint8_t c77[77]);

/* CRC-8/ATM: poly 0x07, init 0x00, no reflection, xorout 0x00. */
uint8_t ft8u_crc8(const uint8_t *data, size_t n);

/* Validate UTF-8 text: 0 ok, or negative FT8U_ERR_*. */
int ft8u_validate_utf8(const uint8_t *s, int n);

/* ---- Receive side (M2: single frame, f2=0 only) ---- */
void ft8u_rx_reset(void);

/* Push one decoded 77-bit payload (10-byte packed, MSB-first, as ftx_message_t.payload).
 * Returns 1/2 when a result was queued, 0 when ignored (continuation/reserved/empty). */
int ft8u_rx_push_payload(const uint8_t payload[10], int slot, int freq, int snr, float dt);

/* Drain queued results; returns number written (<= max). */
int ft8u_drain(ft8u_result_t out[], int max);
void ft8u_set_log_path(const char* path);
void ft8u_file_log(const ft8u_result_t* r);
void ft8u_note_tx(const char* text, int first_slot, int frames);

#ifdef __cplusplus
}
#endif

#endif /* FT8U_H */