/*
 * Interface colours for the stock CMF Watch Pro 2 app.bin (JX402 1.0.0.73).
 *
 * The stock interface is drawn with a dark grey surface, a light grey for secondary text and an
 * orange accent, all in RGB565. This code exchanges those three for colours sent by the phone:
 *
 *   * pictures are changed once, when they are loaded into memory. Shades between black, the
 *     greys and white follow along, and so do blends of the accent with them. White stays white;
 *   * colours set by the app's own code are exchanged on their way into a style.
 *
 * Pictures that hold other colours (photos, other apps' logos, red warnings, watch faces) are not
 * touched; theme_hooks.py makes the list. The colours are kept in a file, so they survive a
 * restart. Without the file everything looks stock.
 *
 * Message: find-my-watch ability 0x5D with command 0x4F, which the stock app ignores: version 1,
 * action (0 stock colours, 1 use these), then surface, secondary and accent as RGB565
 * little-endian. Views that are already open keep their colours until they are opened again.
 *
 * Compiled and attached by theme_hooks.py, which also adds the picture list.
 */
typedef unsigned char u8;
typedef unsigned short u16;
typedef unsigned int u32;

#define FN(address, result, ...) ((result (*)(__VA_ARGS__))((address) | 1))

#define malloc          FN(0x101CE046, void *, u32, const char *)
#define memset          FN(0x101BF3B2, void *, void *, int, u32)
#define fs_open         FN(0x10107030, int, void *, const char *, int)
#define fs_close        FN(0x101071E0, int, void *)
#define fs_read         FN(0x10107238, int, void *, void *, u32)
#define fs_write        FN(0x10107294, int, void *, const void *, u32)
#define fs_unlink       FN(0x1010764C, int, const char *)
#define cache_clean     FN(0x101BEE00, void, void *, u32)

/* End of a file object that only the stock microphone test uses. */
#define THEME           (*(struct theme *volatile *)0x38019B00)
#define THEME_MAGIC     0x454D4854
#define THEME_FILE      "/NAND:/theme.col"
enum { FS_READ = 1, FS_WRITE = 2, FS_CREATE = 0x10 };

enum { PICTURE_ALPHA = 3, PICTURE_PLAIN = 2 };          /* bytes of a pixel */

struct file { u32 magic; u16 color[3], on; };
struct theme {
    u32 magic;
    volatile u32 on;
    u16 color[3];
    u16 grey[64];                                       /* new colour of each grey, by its 6-bit green */
};

/* The watch's description of a picture, and where it was loaded. */
struct picture { u32 type, style, unknown, id; u16 x, y, width, height, bytes; };
struct loaded { const struct picture *about; u8 *pixels; };

#define theme_pictures  ((const u32 *)PICTURES)         /* [0] is the number of pictures, then one bit each */

static inline u32 red(u32 c) { return c >> 11 & 31; }
static inline u32 green(u32 c) { return c >> 5 & 63; }
static inline u32 blue(u32 c) { return c & 31; }

static u32 between(u32 a, u32 b, u32 at, u32 steps)
{
    u32 r = (red(a) * (steps - at) + red(b) * at + steps / 2) / steps;
    u32 g = (green(a) * (steps - at) + green(b) * at + steps / 2) / steps;
    return r << 11 | g << 5 | (blue(a) * (steps - at) + blue(b) * at + steps / 2) / steps;
}

static void use(struct theme *t, const struct file *f)
{
    enum { SURFACE_AT = 11, SECOND_AT = 42 };           /* green of 0x2966 and 0xAD55 */
    t->on = 0;
    for (int i = 0; i < 3; i++)
        t->color[i] = f->color[i];
    for (u32 i = 0; i < 64; i++)
        t->grey[i] = (u16)(i <= SURFACE_AT ? between(0, f->color[0], i, SURFACE_AT)
                         : i <= SECOND_AT ? between(f->color[0], f->color[1], i - SURFACE_AT, SECOND_AT - SURFACE_AT)
                         : between(f->color[1], 0xFFFF, i - SECOND_AT, 63 - SECOND_AT));
    t->on = f->on;
}

static struct theme *current(void)
{
    struct theme *t = THEME;
    return (u32)t >= 0x2F000000 && (u32)t < 0x3C000000 && t->magic == THEME_MAGIC ? t : 0;
}

/* The colours in use. The first call reads them from the file, so it has to come when storage is
 * ready: from a picture that was just read, or from a message. */
static struct theme *theme(void)
{
    struct theme *t = current();
    u32 file[16];
    struct file f;

    if (t)
        return t;
    t = malloc(sizeof *t, "theme");
    if (!t)
        return 0;
    memset(t, 0, sizeof *t);
    t->magic = THEME_MAGIC;
    THEME = t;
    memset(file, 0, sizeof file);
    if (fs_open(file, THEME_FILE, FS_READ) >= 0) {
        if (fs_read(file, &f, sizeof f) == sizeof f && f.magic == THEME_MAGIC)
            use(t, &f);
        fs_close(file);
    }
    return t;
}

static u32 recolor(const struct theme *t, u32 c)
{
    int r = (int)red(c), g = (int)green(c), b = (int)blue(c), warm = r - b, off = g - r - b, share, rest;

    if (warm <= 2 && warm >= -3 && off <= 4 && off >= -4)
        return t->grey[g];
    /* A blend of the accent 0xFA23 (31, 17, 3) and a grey: the share of the accent in 1/28. */
    if (warm <= 0)
        return c;
    share = warm > 28 ? 28 : warm;
    rest = 2 * b - share * 6 / 28;                      /* green of the grey part */
    off = g - share * 17 / 28 - rest;
    if (off > 6 || off < -6)
        return c;
    rest = rest < 0 ? 0 : rest;
    r = (int)(red(t->grey[rest]) + red(t->color[2]) * (u32)share / 28);
    g = (int)(green(t->grey[rest]) + green(t->color[2]) * (u32)share / 28);
    b = (int)(blue(t->grey[rest]) + blue(t->color[2]) * (u32)share / 28);
    return (u32)((r > 31 ? 31 : r) << 11 | (g > 63 ? 63 : g) << 5 | (b > 31 ? 31 : b));
}

static int listed(u32 id)
{
    return id < theme_pictures[0] && (theme_pictures[1 + id / 32] >> id % 32 & 1);
}

/* The app names a resource by its style file. Watch faces have their own, with the same picture numbers. */
static int interface_file(const char *path)
{
    static const char name[] = "bt_watch.sty";
    const char *last = path;
    for (; *path; path++)
        if (*path == '/')
            last = path + 1;
    for (u32 i = 0; i < sizeof name; i++)
        if (last[i] != name[i])
            return 0;
    return 1;
}

/* Replaces the cache flush after a picture was unpacked. `resource` is the open resource file. */
void theme_picture(struct loaded *picture, u32 size, int got, const u8 *resource)
{
    const struct picture *about = picture->about;
    u8 *p = picture->pixels, *end;
    u32 old = 0, new = 0, step = about->bytes;
    struct theme *t;

    if (got < (int)size || !interface_file(*(const char *const *)(resource + 0x94)))
        goto done;
    t = theme();
    if (!t || !t->on || (step != PICTURE_ALPHA && step != PICTURE_PLAIN) || !listed(about->id))
        goto done;
    end = p + (u32)about->width * about->height * step;
    if (step == PICTURE_PLAIN && !((u32)p & 3)) {       /* two pixels at once; most repeat the pair before */
        for (; p + 4 <= end; p += 4) {
            u32 pair = *(u32 *)p;
            if (!pair)
                continue;
            if (pair != old) {
                old = pair;
                new = recolor(t, pair & 0xFFFF) | recolor(t, pair >> 16) << 16;
            }
            *(u32 *)p = new;
        }
        old = new = 0;
    }
    for (; p < end; p += step) {
        u32 c = p[0] | (u32)p[1] << 8;
        if (c != old) {
            old = c;
            new = recolor(t, c);
        }
        p[0] = (u8)new;
        p[1] = (u8)(new >> 8);
    }
done:
    cache_clean(picture->pixels, size);
}

/* Replaces the flush's call: r4 is the loaded picture, r5 the bytes got, r7 the resource, r8 the size. */
__attribute__((naked)) void picture_hook(void)
{
    __asm__(
        "mov  r0, r4          \n"
        "mov  r1, r8          \n"
        "mov  r2, r5          \n"
        "mov  r3, r7          \n"
        "b    theme_picture   \n");
}

/* A colour the app's own code uses. Only its exact greys and accent are exchanged. */
u32 theme_color(u32 c)
{
    struct theme *t;
    u32 i;
    switch (c & 0xFFFF) {
    case 0x18C3: case 0x2104: case 0x2124: case 0x2945: case 0x2966: case 0x4208: case 0x4229: case 0x5AEC:
    case 0x73AF: case 0x8C93: case 0x9492: case 0x9CD3: case 0xAD55: i = green(c); break;
    case 0xFA23: i = 64; break;
    default: return c;
    }
    t = current();
    return !t || !t->on ? c : i < 64 ? t->grey[i] : t->color[2];
}

/* Replaces lv_style_set_prop(style, property, value). */
__attribute__((naked)) void style_hook(void)
{
    __asm__(
        "cmp  r1, #0x20       \n"                       /* background */
        "beq  1f              \n"
        "cmp  r1, #0x22       \n"                       /* its gradient */
        "beq  1f              \n"
        "cmp  r1, #0x30       \n"                       /* border */
        "beq  1f              \n"
        "cmp  r1, #0x36       \n"                       /* outline */
        "beq  1f              \n"
        "cmp  r1, #0x47       \n"                       /* picture tint */
        "beq  1f              \n"
        "cmp  r1, #0x52       \n"                       /* line or arc */
        "beq  1f              \n"
        "cmp  r1, #0x55       \n"                       /* text */
        "bne  2f              \n"
        "1:                   \n"
        "push {r0, r1, r4, lr}\n"
        "mov  r0, r2          \n"
        "bl   theme_color     \n"
        "mov  r2, r0          \n"
        "pop.w {r0, r1, r4, lr}\n"
        "2:                   \n"
        "ldr  r3, =0x101CC637 \n"                       /* stock */
        "ldr.w r12, =0x1013AED5 \n"
        "bx   r12             \n"
        ".ltorg               \n");
}

/* Jumped to by lv_chart_add_series(chart, colour, axis) in place of its first instruction. */
__attribute__((naked)) void chart_hook(void)
{
    __asm__(
        "push {r0, r2, r4, lr}\n"
        "mov  r0, r1          \n"
        "bl   theme_color     \n"
        "mov  r1, r0          \n"
        "pop.w {r0, r2, r4, lr}\n"
        "push.w {r0, r1, r2, r3, r4, r5, r6, r7, r8, lr}\n"  /* stock */
        "ldr.w r12, =0x1013612D \n"
        "bx   r12             \n"
        ".ltorg               \n");
}

/* Runs where phone commands are handled. */
void theme_command(const u8 *in)
{
    struct theme *t;
    u32 file[16];
    struct file f = {THEME_MAGIC, {0, 0, 0}, 1};

    if (in[0] != 1 || in[1] > 1)
        return;
    t = theme();
    if (!in[1]) {
        fs_unlink(THEME_FILE);
        if (t)
            t->on = 0;
        return;
    }
    for (int i = 0; i < 3; i++)
        f.color[i] = (u16)(in[2 + 2 * i] | in[3 + 2 * i] << 8);
    if (t && t->on && t->color[0] == f.color[0] && t->color[1] == f.color[1] && t->color[2] == f.color[2])
        return;                                         /* the phone repeats them on every connection */
    memset(file, 0, sizeof file);
    if (fs_open(file, THEME_FILE, FS_WRITE | FS_CREATE) >= 0) {
        fs_write(file, &f, sizeof f);
        fs_close(file);
    }
    if (t)
        use(t, &f);
}

/* Jumped to where the app loads the command number of a find-my-watch message. NEXT is what was there before. */
__attribute__((naked)) void command_hook(void)
{
    __asm__(
        "ldrh.w r3, [r5, #9]  \n"
        "cmp  r3, #0x4F       \n"
        "beq  1f              \n"
        "ldr  r2, =%c0        \n"
        "bx   r2              \n"
        "1:                   \n"
        "add  r0, r4, #11     \n"
        "bl   theme_command   \n"
        "ldr  r3, =0x100D36AD \n"                       /* done with this command */
        "bx   r3              \n"
        ".ltorg               \n" :: "i"(NEXT));
}
