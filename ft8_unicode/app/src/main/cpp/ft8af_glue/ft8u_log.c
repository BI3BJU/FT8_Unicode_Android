#include "ft8u.h"
#include <stdio.h>
#include <string.h>
#include <pthread.h>

static char g_path[512] = {0};
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;

void ft8u_set_log_path(const char* path)
{
    pthread_mutex_lock(&g_lock);
    if (path) snprintf(g_path, sizeof(g_path), "%s", path);
    else g_path[0] = 0;
    pthread_mutex_unlock(&g_lock);
}

static void json_escape(const char* in, char* out, int cap)
{
    int o = 0;
    for (int i = 0; in[i] && o < cap - 8; ++i) {
        unsigned char c = (unsigned char)in[i];
        if (c == '"' || c == '\\') { out[o++] = '\\'; out[o++] = (char)c; }
        else if (c < 0x20) { o += snprintf(out + o, (size_t)(cap - o), "\\u%04x", c); }
        else out[o++] = (char)c;
    }
    out[o] = 0;
}

void ft8u_file_log(const ft8u_result_t* r)
{
    if (!r) return;
    pthread_mutex_lock(&g_lock);
    if (g_path[0]) {
        FILE* fp = fopen(g_path, "a");
        if (fp) {
            char esc[1024];
            json_escape(r->text, esc, sizeof(esc));
            fprintf(fp,
                    "{\"v\":1,\"ev\":\"RX\",\"slot\":%d,\"freq\":%d,\"snr\":%d,\"dt\":%.3f,\"state\":%d,\"text\":\"%s\"}\n",
                    r->slot, r->freq, r->snr, r->dt, r->state, esc);
            fclose(fp);
        }
    }
    pthread_mutex_unlock(&g_lock);
}