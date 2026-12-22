#include "ft8u.h"
#include <android/log.h>
#include <string.h>
#include <stdio.h>

static uint8_t crc8_table[256];
static int crc8_table_ready = 0;

static void crc8_init(void)
{
    for (int i = 0; i < 256; ++i) {
        uint8_t crc = (uint8_t)i;
        for (int b = 0; b < 8; ++b) {
            crc = (crc & 0x80) ? (uint8_t)((crc << 1) ^ 0x07) : (uint8_t)(crc << 1);
        }
        crc8_table[i] = crc;
    }
    crc8_table_ready = 1;
}

uint8_t ft8u_crc8(const uint8_t *data, size_t n)
{
    if (!crc8_table_ready) crc8_init();
    uint8_t crc = 0x00;
    for (size_t i = 0; i < n; ++i) {
        crc = crc8_table[(uint8_t)(crc ^ data[i])];
    }
    return crc;
}

int ft8u_validate_utf8(const uint8_t *s, int n)
{
    int i = 0;
    while (i < n) {
        uint8_t b = s[i];
        if (b == 0x00) return FT8U_ERR_NUL;
        if (b < 0x80) { i += 1; continue; }
        if (b >= 0xC2 && b <= 0xDF) {
            if (i + 1 >= n || (s[i + 1] & 0xC0) != 0x80) return FT8U_ERR_NON_BMP;
            i += 2; continue;
        }
        if (b >= 0xE0 && b <= 0xEF) {
            if (i + 2 >= n) return FT8U_ERR_NON_BMP;
            uint8_t b1 = s[i + 1], b2 = s[i + 2];
            if ((b1 & 0xC0) != 0x80 || (b2 & 0xC0) != 0x80) return FT8U_ERR_NON_BMP;
            /* UTF-16 surrogate range U+D800..U+DFFF is not valid UTF-8. */
            if (b == 0xED && b1 >= 0xA0) return FT8U_ERR_NON_BMP;
            /* Overlong / out of range checks. */
            if (b == 0xE0 && b1 < 0xA0) return FT8U_ERR_NON_BMP;

            i += 3; continue;
        }
        if (b >= 0xF0 && b <= 0xF4) {
            if (i + 3 >= n) return FT8U_ERR_NON_BMP;
            uint8_t b1 = s[i + 1], b2 = s[i + 2], b3 = s[i + 3];
            if ((b1 & 0xC0) != 0x80 || (b2 & 0xC0) != 0x80 || (b3 & 0xC0) != 0x80) {
                return FT8U_ERR_NON_BMP;
            }
            if (b == 0xF0 && b1 < 0x90) return FT8U_ERR_NON_BMP; /* overlong */
            if (b == 0xF4 && b1 > 0x8F) return FT8U_ERR_NON_BMP; /* > U+10FFFF */
            i += 4; continue;
        }
        return FT8U_ERR_NON_BMP;
    }
    return FT8U_OK;
}

int ft8u_pack(const uint8_t *utf8, int nbytes,
              uint8_t frames[FT8U_MAX_FRAMES][FT8U_FRAME_BYTES],
              uint8_t f2[FT8U_MAX_FRAMES])
{
    if (!utf8 || nbytes < 0 || !frames || !f2) return FT8U_ERR_ARG;

    int begin = 0, end = nbytes;
    while (begin < end && utf8[begin] == ' ') ++begin;
    while (end > begin && utf8[end - 1] == ' ') --end;
    int len = end - begin;
    if (len == 0) return FT8U_ERR_EMPTY;

    int v = ft8u_validate_utf8(utf8 + begin, len);
    if (v != FT8U_OK) return v;
    if (len > FT8U_MAX_BYTES) return FT8U_ERR_TOO_LONG;

    int nframes = (len + 9) / 9; /* ceil((len+1)/9) */
    if (nframes < 1) nframes = 1;
    if (nframes > FT8U_MAX_FRAMES) return FT8U_ERR_TOO_LONG;

    uint8_t data[FT8U_MAX_FRAMES * FT8U_FRAME_BYTES];
    memset(data, 0, sizeof(data));
    memcpy(data, utf8 + begin, (size_t)len);

    int total = nframes * FT8U_FRAME_BYTES;       /* includes CRC byte */
    int payload = total - 1;                      /* 9N-1 bytes covered by CRC */
    uint8_t crc = ft8u_crc8(data, (size_t)payload);
    data[payload] = crc;

    memset(frames, 0, (size_t)FT8U_MAX_FRAMES * FT8U_FRAME_BYTES);
    for (int i = 0; i < nframes; ++i) {
        memcpy(frames[i], data + i * FT8U_FRAME_BYTES, FT8U_FRAME_BYTES);
        f2[i] = (i == nframes - 1) ? 0 : 1;
    }
    return nframes;
}

void ft8u_frame_bits(const uint8_t frames[FT8U_MAX_FRAMES][FT8U_FRAME_BYTES],
                     const uint8_t f2[FT8U_MAX_FRAMES],
                     int idx, uint8_t c77[77])
{
    memset(c77, 0, 77);
    if (!frames || !f2 || !c77 || idx < 1 || idx > FT8U_MAX_FRAMES) return;

    const uint8_t *f = frames[idx - 1];
    int f2v = f2 ? (f2[idx - 1] & 0x03) : 0;

    /* P = (d72 << 5) | (f2 << 3) | 6, emitted MSB-first. */
    int bit = 0;
    for (int i = 0; i < FT8U_FRAME_BYTES; ++i) {
        uint8_t b = f[i];
        for (int k = 7; k >= 0; --k) {
            c77[bit++] = (uint8_t)((b >> k) & 1);
        }
    }
    for (int k = 1; k >= 0; --k) {
        c77[bit++] = (uint8_t)((f2v >> k) & 1);
    }
    c77[bit++] = 1; /* i3 = 6 = 110 */
    c77[bit++] = 1;
    c77[bit++] = 0;
}
/* ------------------------------------------------------------------------- */
/* Receive side (M2: single frame, f2=0 only)                                */
/* ------------------------------------------------------------------------- */
#include <pthread.h>

static ft8u_result_t rx_queue[FT8U_RX_QUEUE];
static int rx_head = 0;
static int rx_count = 0;
static pthread_mutex_t rx_lock = PTHREAD_MUTEX_INITIALIZER;

/* Half-duplex: text we just transmitted, so its acoustic echo is dropped before
 * it reaches the UI queue or the file log. */
static char g_tx_text[144];
static int g_tx_first_slot = -1;
static int g_tx_last_slot = -1;
static pthread_mutex_t g_tx_lock = PTHREAD_MUTEX_INITIALIZER;

void ft8u_note_tx(const char* text, int first_slot, int frames)
{
    pthread_mutex_lock(&g_tx_lock);
    if (text) snprintf(g_tx_text, sizeof(g_tx_text), "%s", text);
    else g_tx_text[0] = 0;
    g_tx_first_slot = first_slot;
    g_tx_last_slot = first_slot + (frames > 0 ? frames : 1);
    pthread_mutex_unlock(&g_tx_lock);
}

static int ft8u_is_own_slot(int slot)
{
    int own = 0;
    pthread_mutex_lock(&g_tx_lock);
    own = (slot >= g_tx_first_slot && slot <= g_tx_last_slot);
    pthread_mutex_unlock(&g_tx_lock);
    return own;
}

static int ft8u_is_own_echo(int slot, const char* text)
{
    int own = 0;
    pthread_mutex_lock(&g_tx_lock);
    if (g_tx_text[0] && text && slot >= g_tx_first_slot && slot <= g_tx_last_slot &&
        strcmp(text, g_tx_text) == 0) own = 1;
    pthread_mutex_unlock(&g_tx_lock);
    return own;
}

/* Recently emitted frames, independent of the drainable queue, so fast/deep passes
 * that are drained between pushes are still deduplicated. */
#define FT8U_RECENT_MAX 32
static struct { int slot; char text[512]; } g_recent[FT8U_RECENT_MAX];
static int g_recent_count = 0;
static int g_recent_next = 0;

/* Multi-frame reassembly sessions (Phase 2): continuation frames f2=1 carry 9 bytes,
 * the tail f2=0 carries 8 data bytes + CRC8. */
#define FT8U_MAX_SESS 8
typedef struct {
    int active;
    int freq0;
    int first_slot;
    int last_slot;
    int len;
    int disp_len;
    uint8_t buf[144];
    char disp[512];
} ft8u_sess_t;
static ft8u_sess_t g_sess[FT8U_MAX_SESS];

/* Content de-duplication: late/subtract passes can re-decode an earlier slot's
 * frame under the current slot number, so matching on slot alone is not enough.
 * Identical 72-bit payloads seen recently are dropped. */
#define FT8U_FRAME_CACHE 48
static struct { uint8_t d[9]; int slot; } g_frame_cache[FT8U_FRAME_CACHE];
static int g_frame_count = 0;
static int g_frame_next = 0;

static int frame_cache_seen(const uint8_t d[9], int slot)
{
    for (int i = 0; i < g_frame_count; ++i) {
        int ds = g_frame_cache[i].slot - slot;
        if (ds < 0) ds = -ds;
        if (ds <= 2 && memcmp(g_frame_cache[i].d, d, 9) == 0) return 1;
    }
    memcpy(g_frame_cache[g_frame_next].d, d, 9);
    g_frame_cache[g_frame_next].slot = slot;
    g_frame_next = (g_frame_next + 1) % FT8U_FRAME_CACHE;
    if (g_frame_count < FT8U_FRAME_CACHE) ++g_frame_count;
    return 0;
}


static void sess_reset(ft8u_sess_t* s)
{
    s->active = 0;
    s->len = 0;
    s->disp_len = 0;
    s->freq0 = 0;
    s->first_slot = 0;
    s->last_slot = -1;
    s->disp[0] = 0;
}

static ft8u_sess_t* sess_find(int slot, int freq)
{
    for (int i = 0; i < FT8U_MAX_SESS; ++i) {
        ft8u_sess_t* s = &g_sess[i];
        if (!s->active) continue;
        if (slot - s->last_slot > 4) { sess_reset(s); continue; }
        int df = freq - s->freq0;
        if (df < 0) df = -df;
        if (df <= 10 && slot - s->last_slot <= 4) { return s; }
    }
    return 0;
}

static ft8u_sess_t* sess_new(int slot, int freq)
{
    ft8u_sess_t* oldest = &g_sess[0];
    for (int i = 0; i < FT8U_MAX_SESS; ++i) {
        if (!g_sess[i].active) { oldest = &g_sess[i]; break; }
        if (g_sess[i].last_slot < oldest->last_slot) oldest = &g_sess[i];
    }
    sess_reset(oldest);
    oldest->active = 1;
    oldest->freq0 = freq;
    oldest->first_slot = slot;
    oldest->last_slot = slot;
    return oldest;
}

void ft8u_rx_reset(void)
{
    pthread_mutex_lock(&rx_lock);
    rx_head = 0;
    rx_count = 0;
    for (int i = 0; i < FT8U_MAX_SESS; ++i) sess_reset(&g_sess[i]);
    g_recent_count = 0;
    g_recent_next = 0;
    g_frame_count = 0;
    g_frame_next = 0;
    pthread_mutex_unlock(&rx_lock);
}

static void sess_disp_append(ft8u_sess_t* s, const uint8_t* p, int n)
{
    if (!s || !p || n <= 0) return;
    if (s->disp_len + n >= (int)sizeof(s->disp)) return;
    memcpy(s->disp + s->disp_len, p, (size_t)n);
    s->disp_len += n;
    s->disp[s->disp_len] = 0;
}

static void sess_disp_gap(ft8u_sess_t* s, int slot)
{
    if (!s || s->len <= 0) return;
    int missing = slot - s->last_slot - 1;
    for (int i = 0; i < missing; ++i) {
        if (s->disp_len + 3 >= (int)sizeof(s->disp)) break;
        memcpy(s->disp + s->disp_len, "\xEF\xBF\xBD", 3); /* U+FFFD per missing frame */
        s->disp_len += 3;
    }
    s->disp[s->disp_len] = 0;
}

/* Caller holds rx_lock. */
static int enqueue_locked(const ft8u_result_t* r)
{
    if (!r) return 0;
    if (rx_count == FT8U_RX_QUEUE) {
        rx_head = (rx_head + 1) % FT8U_RX_QUEUE;
        --rx_count;
    }
    int tail = (rx_head + rx_count) % FT8U_RX_QUEUE;
    rx_queue[tail] = *r;
    ++rx_count;
    return 1;
}

/* Final result: dedupe against recently emitted frames (caller holds rx_lock). */
static int enqueue_final_locked(const ft8u_result_t* r)
{
    for (int i = 0; i < g_recent_count; ++i) {
        if (g_recent[i].slot == r->slot && strcmp(g_recent[i].text, r->text) == 0) return 0;
    }
    if (!enqueue_locked(r)) return 0;
    snprintf(g_recent[g_recent_next].text, sizeof(g_recent[g_recent_next].text), "%s", r->text);
    g_recent[g_recent_next].slot = r->slot;
    g_recent_next = (g_recent_next + 1) % FT8U_RECENT_MAX;
    if (g_recent_count < FT8U_RECENT_MAX) ++g_recent_count;
    return 1;
}

static int utf8_seq_len(const uint8_t* s, int n)
{
    if (n <= 0) return 0;
    uint8_t c = s[0];
    int len;
    if (c < 0x80) len = 1;
    else if ((c & 0xE0) == 0xC0) len = 2;
    else if ((c & 0xF0) == 0xE0) len = 3;
    else if ((c & 0xF8) == 0xF0) len = 4;
    else return 0;
    if (len > n) return 0;
    for (int i = 1; i < len; ++i) {
        if ((s[i] & 0xC0) != 0x80) return 0;
    }
    return len;
}

/* Make arbitrary bytes safe for NewStringUTF: invalid sequences become U+FFFD. */
static void utf8_sanitize(const uint8_t* in, int n, char* out, int cap)
{
    int o = 0;
    int i = 0;
    while (i < n && o < cap - 4) {
        int len = utf8_seq_len(in + i, n - i);
        if (len <= 0) {
            memcpy(out + o, "\xEF\xBF\xBD", 3);
            o += 3;
            ++i;
        } else {
            memcpy(out + o, in + i, (size_t)len);
            o += len;
            i += len;
        }
    }
    out[o] = 0;
}

static int payload_bit(const uint8_t payload[10], int i)
{
    return (payload[i >> 3] >> (7 - (i & 7))) & 1;
}

int ft8u_rx_push_payload(const uint8_t payload[10], int slot, int freq, int snr, float dt)
{
    if (!payload) return 0;

    int i3 = (payload_bit(payload, 74) << 2) | (payload_bit(payload, 75) << 1) | payload_bit(payload, 76);
    if (i3 != FT8U_I3) return 0;

    int f2 = (payload_bit(payload, 72) << 1) | payload_bit(payload, 73);
    __android_log_print(ANDROID_LOG_INFO, "Ft8u", "rx i3=6 f2=%d slot=%d freq=%d", f2, slot, freq);
    if (ft8u_is_own_slot(slot)) return 0; /* half-duplex: ignore anything in our own TX slots */

    uint8_t d72[9];
    memset(d72, 0, sizeof(d72));
    for (int i = 0; i < 72; ++i) {
        if (payload_bit(payload, i)) d72[i >> 3] |= (uint8_t)(0x80 >> (i & 7));
    }

    if (frame_cache_seen(d72, slot)) return 0; /* duplicate decode of an earlier slot */
    uint8_t data[FT8U_MAX_BYTES];
    int len = 0;
    int state = 0;
    uint8_t crc = d72[8];
    char final_text[512];
    int final_len = 0;

    if (f2 == 1) {
        ft8u_result_t partial;
        memset(&partial, 0, sizeof(partial));
        pthread_mutex_lock(&rx_lock);
        ft8u_sess_t* s = sess_find(slot, freq);
        if (!s) s = sess_new(slot, freq);
        if (s->len > 0 && s->last_slot == slot) {
            pthread_mutex_unlock(&rx_lock);
            return 0; /* duplicate decode of this frame */
        }
        if (s->len + 9 > FT8U_MAX_BYTES) {
            sess_reset(s);
            pthread_mutex_unlock(&rx_lock);
            return 0;
        }
        sess_disp_gap(s, slot);
        memcpy(s->buf + s->len, d72, 9);
        s->len += 9;
        sess_disp_append(s, d72, 9);
        s->last_slot = slot;

        /* Stream the partial text so the UI can append it in place. */
        partial.state = 0;
        partial.freq = freq;
        partial.snr = snr;
        partial.dt = dt;
        partial.slot = s->first_slot;
        utf8_sanitize((const uint8_t*)s->disp, s->disp_len, partial.text, (int)sizeof(partial.text));
        enqueue_locked(&partial);
        pthread_mutex_unlock(&rx_lock);
        return 0;
    }

    if (f2 != 0) return 0;

    pthread_mutex_lock(&rx_lock);
    ft8u_sess_t* s = sess_find(slot, freq);
    if (s) {
        if (s->len > 0 && s->last_slot == slot) {
            pthread_mutex_unlock(&rx_lock);
            return 0; /* duplicate decode of the tail frame */
        }
        if (s->len + 8 > FT8U_MAX_BYTES) {
            sess_reset(s);
            pthread_mutex_unlock(&rx_lock);
            return 0;
        }
        sess_disp_gap(s, slot);
        memcpy(s->buf + s->len, d72, 8);
        s->len += 8;
        len = s->len;
        memcpy(data, s->buf, (size_t)len);
        sess_disp_append(s, d72, 8);
        state = (ft8u_crc8(data, (size_t)len) == crc) ? 1 : 2;
        if (state == 1) {
            /* Complete: use the raw data (no placeholders). */
            int tl = len;
            while (tl > 0 && data[tl - 1] == 0x00) --tl;
            if (tl > 0) {
                int c = tl > 511 ? 511 : tl;
                memcpy(final_text, data, (size_t)c);
                final_len = c;
            }
        } else if (s->disp_len > 0) {
            utf8_sanitize((const uint8_t*)s->disp, s->disp_len, final_text, (int)sizeof(final_text));
            final_len = (int)strlen(final_text);
        }
        int first_slot = s->first_slot;
        sess_reset(s);
        pthread_mutex_unlock(&rx_lock);
        if (final_len == 0) return 0;
        final_text[final_len] = 0;
        ft8u_result_t r;
        memset(&r, 0, sizeof(r));
        r.state = state;
        r.freq = freq;
        r.snr = snr;
        r.dt = dt;
        r.slot = first_slot;
        memcpy(r.text, final_text, (size_t)final_len);
        r.text[final_len] = 0;
        if (ft8u_is_own_echo(r.slot, r.text)) return 0;
        pthread_mutex_lock(&rx_lock);
        if (enqueue_final_locked(&r) == 0) {
            pthread_mutex_unlock(&rx_lock);
            return 0;
        }
        pthread_mutex_unlock(&rx_lock);
        /* RX events are logged by the Kotlin layer in the Windows-compatible format. */
        return state;
    }
    pthread_mutex_unlock(&rx_lock);

    /* No session: single frame (8 data bytes + CRC), unless this is a repeat decode
     * of a tail frame already folded into a session in this slot. */
    len = 8;
    memcpy(data, d72, 8);
    state = (ft8u_crc8(data, (size_t)len) == crc) ? 1 : 2;
    if (state != 1) return 0; /* lone CRC failure: almost always noise, do not surface */
    int tlen = len;
    while (tlen > 0 && data[tlen - 1] == 0x00) --tlen;
    if (tlen == 0) return 0;
    if (tlen > (int)sizeof(final_text) - 1) tlen = (int)sizeof(final_text) - 1;
    memcpy(final_text, data, (size_t)tlen);
    final_text[tlen] = 0;

    ft8u_result_t r;
    memset(&r, 0, sizeof(r));
    r.state = state;
    r.freq = freq;
    r.snr = snr;
    r.dt = dt;
    r.slot = slot;
    memcpy(r.text, final_text, (size_t)tlen);
    r.text[tlen] = 0;
    if (ft8u_is_own_echo(r.slot, r.text)) return 0;
    pthread_mutex_lock(&rx_lock);
    if (enqueue_final_locked(&r) == 0) {
        pthread_mutex_unlock(&rx_lock);
        return 0;
    }
    pthread_mutex_unlock(&rx_lock);
    /* RX events are logged by the Kotlin layer in the Windows-compatible format. */
    return state;
}

int ft8u_drain(ft8u_result_t out[], int max)
{
    if (!out || max <= 0) return 0;
    int n = 0;
    pthread_mutex_lock(&rx_lock);
    while (n < max && rx_count > 0) {
        out[n++] = rx_queue[rx_head];
        rx_head = (rx_head + 1) % FT8U_RX_QUEUE;
        --rx_count;
    }
    pthread_mutex_unlock(&rx_lock);
    return n;
}
