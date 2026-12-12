/*
 * User-replaceable sounds for the stock CMF Watch Pro 2 app.bin (JX402 1.0.0.73).
 *
 * The stock ring player plays .act files through the audio DSP. That format is undocumented, so
 * replaced sounds are stored as IMA ADPCM and decoded here, then written to an ordinary audio
 * track, like the stock app's own PCM player does for its microphone test.
 *
 * File: "SND1", number of samples (u32), then 4-bit IMA ADPCM, low nibble first, starting from
 * predictor 0 and step index 0. 16 kHz mono.
 *
 * Compiled and attached by sound_hooks.py.
 */
typedef unsigned char u8;
typedef unsigned short u16;
typedef unsigned int u32;
typedef short s16;

#define FN(address, result, ...) ((result (*)(__VA_ARGS__))((address) | 1))

#define tts_play        FN(0x10149CB4, int, const char *, int, int, int, int)
#define tts_stop        FN(0x10149E0C, int, int)
#define ring_event      FN(0x100C1DF0, void, int, int)
#define fs_open         FN(0x10107030, int, void *, const char *, int)
#define fs_close        FN(0x101071E0, int, void *)
#define fs_read         FN(0x10107238, int, void *, void *, u32)
#define fs_unlink       FN(0x1010764C, int, const char *)
#define fs_rename       FN(0x10107704, int, const char *, const char *)
#define snprintf        FN(0x101AA780, int, char *, u32, const char *, ...)
#define malloc          FN(0x101CE046, void *, u32, const char *)
#define memset          FN(0x101BF3B2, void *, void *, int, u32)
#define thread_create   FN(0x101BE1A2, void *, void *, u32, void (*)(void *), void *, void *, void *, int, u32, int)
#define sleep_ms        FN(0x101BE1EC, int, int)
#define sem_init        FN(0x101DAE76, int, void *, u32, u32)
#define sem_take        FN(0x101BE202, int, void *, int)
#define sem_give        FN(0x10199F88, void, void *)
#define wake_lock       FN(0x100F0CD4, int, int, int)
#define wake_unlock     FN(0x100F0DC4, int, int, int)
#define ring_init       FN(0x10147408, void *, void *, u32)
#define ring_free       FN(0x101CE0EA, void, void *)
#define track_create    FN(0x1014EDEC, void *, int, int, int, int, void *, void *, void *)
#define track_stream    FN(0x1014F554, void *, void *)
#define track_start     FN(0x1014F3FC, int, void *)
#define track_flush     FN(0x1014F7F8, int, void *)
#define track_stop      FN(0x1014F1C8, int, void *)
#define track_destroy   FN(0x1014F118, int, void *)
#define stream_space    FN(0x101CE410, int, void *)
#define stream_write    FN(0x10147890, int, void *, const void *, u32)

#define TRACK_CALLBACK  ((void *)0x101B59E9)            /* returns at once */
#define RING_TYPE       (*(volatile u8 *)0x38007799)    /* sound being played */

/* Only the stock microphone test uses this word; it keeps a time in seconds there. */
#define PLAYER          (*(struct player *volatile *)0x38019B04)
#define PLAYER_MAGIC    0x534E4450

#define FILE_MAGIC      0x31444E53                      /* "SND1" */
#define SLOTS           0xB6                            /* 1 call, 2 alarm, 4 reminder, 5 find, 7 message */
#define ID_BASE         0x534E4400
#define STREAM_TTS      4                               /* volume group of the stock sounds */
#define SAMPLES         256
#define TAIL            (4096 / SAMPLES)                /* silence that pushes the end through the buffer */
#define STACK           4096

struct player {
    u32 magic;
    volatile u32 turn;                                  /* changes with every start and stop */
    volatile u32 wanted;                                /* turn that has something to play */
    volatile u8 playing;
    char path[20];
    u32 sem[8];
    u32 file[16];
    u8 packed[SAMPLES / 2];
    s16 pcm[SAMPLES];
    u8 buffer[8192];
    u8 stack[STACK] __attribute__((aligned(64)));
};

static const s16 steps[89] = {
    7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107,
    118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963,
    1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894,
    6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794,
    32767};
static const signed char moves[8] = {-1, -1, -1, -1, 2, 4, 6, 8};

static void play_file(struct player *p, u32 turn)
{
    u32 header[2];
    void *ring, *track, *stream;
    int value = 0, index = 0, tail = TAIL;

    memset(p->file, 0, sizeof p->file);
    if (fs_open(p->file, p->path, 1) < 0)
        return;
    if (fs_read(p->file, header, 8) != 8 || header[0] != FILE_MAGIC)
        goto close;
    ring = ring_init(p->buffer, sizeof p->buffer);
    if (!ring)
        goto close;
    track = track_create(STREAM_TTS, 16, 1, 1, ring, TRACK_CALLBACK, 0);
    if (!track)
        goto free;
    stream = track_stream(track);
    track_start(track);

    while (p->turn == turn) {
        u32 count = 0;
        if (stream_space(stream) < (int)sizeof p->pcm) {
            sleep_ms(4);
            continue;
        }
        if (header[1]) {
            int got = fs_read(p->file, p->packed, sizeof p->packed);
            count = got > 0 ? (u32)got * 2 : 0;
            if (count > header[1])
                count = header[1];
            header[1] = count < SAMPLES ? 0 : header[1] - count;
        } else if (--tail < 0) {
            break;
        }
        for (u32 i = 0; i < SAMPLES; i++) {
            if (i < count) {
                u32 code = p->packed[i / 2] >> (i & 1 ? 4 : 0) & 15;
                int step = steps[index], change = step >> 3;
                if (code & 4) change += step;
                if (code & 2) change += step >> 1;
                if (code & 1) change += step >> 2;
                value += code & 8 ? -change : change;
                if (value > 32767) value = 32767;
                if (value < -32768) value = -32768;
                index += moves[code & 7];
                if (index < 0) index = 0;
                if (index > 88) index = 88;
            } else {
                value -= value >> 4;                    /* glide to silence instead of a click */
                if (value < 16 && value > -16) value = 0;
            }
            p->pcm[i] = (s16)value;
        }
        stream_write(stream, p->pcm, sizeof p->pcm);
    }
    if (p->turn == turn)
        track_flush(track);
    track_stop(track);
    track_destroy(track);
free:
    ring_free(ring);
close:
    fs_close(p->file);
}

static void player_thread(void *arg)
{
    struct player *p = arg;
    for (;;) {
        u32 turn;
        sem_take(p->sem, -1);
        turn = p->wanted;
        p->playing = 1;
        if (p->turn == turn) {
            wake_lock(0, 1);
            play_file(p, turn);
            wake_unlock(0, 1);
        }
        /* Cleared first: the ring player may hold its lock and wait for this in stop_sound. */
        p->playing = 0;
        if (p->turn == turn)
            ring_event(0, 2);                           /* ended by itself: repeat or finish */
    }
}

static struct player *player(void)
{
    struct player *p = PLAYER;
    return (u32)p >= 0x2F000000 && (u32)p < 0x3C000000 && p->magic == PLAYER_MAGIC ? p : 0;
}

static void stop_sound(void)
{
    struct player *p = player();
    if (!p)
        return;
    p->turn++;
    for (int i = 0; i < 250 && p->playing; i++)
        sleep_ms(4);
}

static void name(char *out, u32 type, const char *kind)
{
    snprintf(out, 20, "/NAND:/snd%u.%s", type, kind);
}

/* Replaces the ring player's call of tts_play. */
int play_hook(const char *stock, int mode, int a, int b, int c)
{
    u32 type = RING_TYPE, file[16], header[2];
    struct player *p;
    char path[20];

    if (type > 7 || !(SLOTS >> type & 1))
        goto stock;
    name(path, type, "adp");
    memset(file, 0, sizeof file);
    if (fs_open(file, path, 1) < 0)
        goto stock;
    if (fs_read(file, header, 8) != 8)
        header[0] = 0;
    fs_close(file);
    if (header[0] != FILE_MAGIC)
        goto stock;
    p = player();
    if (!p) {
        void *raw = malloc(sizeof *p + 64, "snd");
        if (!raw)
            goto stock;
        p = (struct player *)(((u32)raw + 63) & ~63u);
        memset(p, 0, sizeof *p);
        sem_init(p->sem, 0, 1);
        p->magic = PLAYER_MAGIC;
        thread_create(p->stack, STACK, player_thread, p, 0, 0, 5, 0, 0);
        PLAYER = p;
    }
    name(p->path, type, "adp");
    p->wanted = ++p->turn;
    sem_give(p->sem);
    return 0;
stock:
    return tts_play(stock, mode, a, b, c);
}

/* Replaces the ring player's call of tts_stop. */
int stop_hook(int arg)
{
    stop_sound();
    return tts_stop(arg);
}

/* A finished upload for a sound slot: id is ID_BASE + type, + 8 to go back to the stock sound. */
int store_sound(int complete, u32 id)
{
    char from[40], to[20];
    u32 type = id & 7;

    if (complete != 1 || id >> 4 != ID_BASE >> 4 || !(SLOTS >> type & 1))
        return -5;
    stop_sound();
    snprintf(from, sizeof from, "/NAND:/%u.wfdl", id);
    name(to, type, "sbc");                              /* formats of earlier builds */
    fs_unlink(to);
    name(to, type, "act");
    fs_unlink(to);
    name(to, type, "adp");
    fs_unlink(to);
    if (id & 8) {
        fs_unlink(from);
        return 0;
    }
    return fs_rename(from, to);
}

/* Jumped to where the stock app has loaded nothing yet of a finished watch-face upload. */
__attribute__((naked)) void finish_hook(void)
{
    __asm__(
        "ldr  r3, =0x3804C063 \n"                       /* +1 face to replace, +5 new face */
        "ldr.w r1, [r3, #5]   \n"
        "ldr.w r0, [r3, #1]   \n"
        "ldr  r2, =0x534E4431 \n"
        "cmp  r0, r2          \n"
        "beq  1f              \n"
        "ldr  r3, =0x100EB779 \n"                       /* install the face */
        "bx   r3              \n"
        "1:                   \n"
        "mov  r0, r6          \n"                       /* 1 when the whole file arrived */
        "bl   store_sound     \n"
        "ldr  r3, =0x100EB77D \n"                       /* report r0 to the phone */
        "bx   r3              \n"
        ".ltorg               \n");
}
