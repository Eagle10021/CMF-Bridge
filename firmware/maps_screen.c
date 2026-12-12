/*
 * Directions screen for the stock CMF Watch Pro 2 app.bin (JX402 1.0.0.73).
 *
 * The phone reads the directions and sends the words, an arrow number and the colours. They arrive
 * as find-my-watch ability 0x5D with command 0x4E, which the stock app ignores, and are shown in its
 * unused DEMO3D popup. Compiled and attached by maps_hooks.py.
 *
 * Message: version 1, action (0 close, 1 update, 2 update and alert), arrow (1...18, the numbers
 * of NavigationInfoSpec.ACTION_*), shape (1...6), six RGB565 little-endian colours (shape, arrow,
 * distance, street, arrival, arrival's pill), then distance, street and arrival, each one length
 * byte + UTF-8.
 */
typedef unsigned char u8;
typedef unsigned short u16;
typedef unsigned int u32;

#define FN(address, result, ...) ((result (*)(__VA_ARGS__))((address) | 1))

#define malloc          FN(0x101CE046, void *, u32, const char *)
#define memset          FN(0x101BF3B2, void *, void *, int, u32)
#define setting_set     FN(0x100E08B8, int, int, void *, u32)
#define popup_open      FN(0x100D5E34, int, int, void *)
#define popup_close     FN(0x100D6460, int, int, int)
#define obj_create      FN(0x10127CFC, void *, void *)
#define obj_clean       FN(0x1012C880, void, void *)
#define obj_set_size    FN(0x101294C8, void, void *, int, int)
#define obj_align       FN(0x101C5DE4, void, void *, int, int, int)
#define obj_style       FN(0x101C6F9A, void, void *, int, u32, u32)
#define obj_clear_flag  FN(0x10127E7C, void, void *, u32)
#define label_create    FN(0x1013F5F0, void *, void *)
#define label_set_text  FN(0x101400A4, void, void *, const char *)
#define label_set_mode  FN(0x1014051C, void, void *, int)
#define timer_create    FN(0x1013B10C, void *, void (*)(void *), u32, void *)
#define timer_delete    FN(0x1013B1A4, void, void *)

/* Only the stock microphone test uses this word. */
#define ROUTE           (*(struct route *volatile *)0x38019AD8)
/* The popup on screen, 0 for none. */
#define CURRENT_POPUP   (*(volatile u16 *)0x3800FAF6)
#define ROUTE_MAGIC     0x534E4156
#define MOTOR           0x26

#define POPUP           0xF8
#define SCREEN          466
#define SIZE_CONTENT    0x200007D1
enum { EV_CREATE = 0x19, EV_DELETE = 0x1A, EV_GONE = 0x1B, EV_KEY = 0x1D };
enum { ALIGN_TOP_MID = 2 };
enum { BG_COLOR = 0x20, BG_OPA = 0x21, RADIUS = 0x0B, TEXT_COLOR = 0x55, TEXT_OPA = 0x56, TEXT_FONT = 0x57, TEXT_ALIGN = 0x5B,
       BORDER_WIDTH = 0x32, PAD_TOP = 0x10, PAD_BOTTOM = 0x11, PAD_LEFT = 0x12, PAD_RIGHT = 0x13 };

struct glyph { u32 bits : 20, advance : 12; u8 w, h; signed char x, y; };
struct cmap { u32 first; u16 length, glyph; const u16 *codes; const void *offsets; u16 count; u8 type; };
struct font_data { const u8 *bits; const struct glyph *glyphs; const struct cmap *cmaps; const void *kerning;
                   u16 scale, format; void *cache; };
struct font { const void *dsc, *bitmap; int line_height, base_line; u32 flags; const struct font_data *data;
              const void *fallback, *user; };
#define GLYPH_DSC       ((const void *)0x101384F1)
#define GLYPH_BITMAP    ((const void *)0x1013849D)
#define FONT_FLAGS      0x1FD00
#include "maps_assets/fonts.h"

enum { SHAPE, ARROW, DISTANCE, STREET, ARRIVAL, PARTS, PILL = PARTS, COLORS };

struct step {
    u16 color[COLORS];
    char text[PARTS][100];
};

struct route {
    u32 magic;
    volatile u32 turn;                                  /* step[turn & 1] is complete */
    volatile u8 shown, dismissed;
    struct step step[2];
};

struct view {
    void *timer, *root, *part[PARTS];
    u32 turn;
};

static struct route *route(void)
{
    struct route *r = ROUTE;
    return (u32)r >= 0x2F000000 && (u32)r < 0x3C000000 && r->magic == ROUTE_MAGIC ? r : 0;
}

static void refresh(struct view *v)
{
    struct route *r = route();
    const struct step *s;
    if (!r || r->turn == v->turn)
        return;
    v->turn = r->turn;
    s = &r->step[v->turn & 1];
    for (int i = 0; i < PARTS; i++) {
        obj_style(v->part[i], TEXT_COLOR, s->color[i], 0);
        label_set_text(v->part[i], s->text[i]);
    }
    obj_style(v->part[ARRIVAL], BG_COLOR, s->color[PILL], 0);
    obj_style(v->part[ARRIVAL], BG_OPA, s->text[ARRIVAL][0] ? 255 : 0, 0);
}

static void tick(void *timer)
{
    refresh(*(struct view **)((u8 *)timer + 12));
}

static void *part(void *parent, const struct font *font, int y, int width, int height)
{
    void *label = label_create(parent);
    obj_set_size(label, width, height);
    obj_style(label, TEXT_FONT, (u32)font, 0);
    obj_style(label, TEXT_OPA, 255, 0);
    obj_style(label, TEXT_ALIGN, 2, 0);                 /* centre */
    obj_align(label, ALIGN_TOP_MID, 0, y);
    return label;
}

static void create(struct view *v, void *parent)
{
    memset(v, 0, sizeof *v);
    v->root = obj_create(parent);
    obj_set_size(v->root, SCREEN, SCREEN);
    obj_align(v->root, ALIGN_TOP_MID, 0, 0);
    obj_style(v->root, BG_COLOR, 0, 0);
    obj_style(v->root, BG_OPA, 255, 0);
    obj_style(v->root, RADIUS, 0, 0);
    obj_style(v->root, BORDER_WIDTH, 0, 0);
    for (int side = PAD_TOP; side <= PAD_RIGHT; side++)
        obj_style(v->root, side, 0, 0);
    obj_clear_flag(v->root, 1 << 4);                    /* scrollable */
    v->part[ARRIVAL] = part(v->root, &font_small, 24, SIZE_CONTENT, 44);
    obj_style(v->part[ARRIVAL], RADIUS, 22, 0);
    obj_style(v->part[ARRIVAL], PAD_LEFT, 18, 0);
    obj_style(v->part[ARRIVAL], PAD_RIGHT, 18, 0);
    obj_style(v->part[ARRIVAL], PAD_TOP, 4, 0);
    v->part[SHAPE] = part(v->root, &font_shape, 78, 184, 184);
    v->part[ARROW] = part(v->root, &font_arrow, 78 + (184 - 156) / 2, 184, 156);
    v->part[DISTANCE] = part(v->root, &font_distance, 249, 430, 102);
    v->part[STREET] = part(v->root, &font_street, 348, 350, 92);
    label_set_mode(v->part[STREET], 1);                 /* cut long names with dots */
    v->turn = ~0u;
    refresh(v);
    v->timer = timer_create(tick, 150, v);
}

/* The DEMO3D popup's handler: popup, event, message, screen object with the popup's memory at +0x10. */
int maps_popup(u32 popup, u32 event, u32 *message, void *parent)
{
    struct view *v;
    struct route *r = route();

    if (!parent || popup != POPUP)
        return 0;
    v = *(struct view **)((u8 *)parent + 0x10);
    if (!v)
        return 0;
    switch (event) {
    case EV_CREATE:
        create(v, parent);
        if (r)
            r->shown = 1;
        break;
    case EV_DELETE:
    case EV_GONE:
        if (v->timer)
            timer_delete(v->timer);
        v->timer = 0;
        obj_clean(parent);
        if (r)
            r->shown = 0;
        break;
    case EV_KEY:
        if (message && (*message == 0x4000001 || (u16)*message == 0x71)) {
            ((u8 *)message)[4] = 1;                     /* handled: the crown closes the screen */
            popup_close(POPUP, 0);
            if (r)
                r->dismissed = 1;                       /* until the next alert */
        }
        break;
    }
    return 0;
}

static const u8 *take(const u8 *in, char *out, u32 space)
{
    u32 n = *in++, i;
    for (i = 0; i < n && i + 1 < space; i++)
        out[i] = (char)in[i];
    while (i && i < n && ((u8)in[i] & 0xC0) == 0x80)    /* not in the middle of a character */
        i--;
    out[i] = 0;
    return in + n;
}

/* Runs where phone commands are handled. */
void maps_command(const u8 *in)
{
    struct route *r = route();
    struct step *s;
    u32 action = in[1], arrow = in[2], shape = in[3];

    if (in[0] != 1)
        return;
    if (!action) {
        if (r) {
            if (r->shown)
                popup_close(POPUP, 0);
            r->dismissed = 0;
        }
        return;
    }
    if (!r) {
        r = malloc(sizeof *r, "maps");
        if (!r)
            return;
        memset(r, 0, sizeof *r);
        r->magic = ROUTE_MAGIC;
        ROUTE = r;
    }
    s = &r->step[(r->turn + 1) & 1];
    for (int i = 0; i < COLORS; i++)
        s->color[i] = (u16)(in[4 + 2 * i] | in[5 + 2 * i] << 8);
    s->text[SHAPE][0] = shape >= 1 && shape <= 6 ? (char)('A' + shape - 1) : 'A';
    s->text[SHAPE][1] = 0;
    s->text[ARROW][0] = arrow >= 1 && arrow <= 18 ? (char)('A' + arrow - 1) : 'A';
    s->text[ARROW][1] = 0;
    in = take(in + 16, s->text[DISTANCE], sizeof s->text[0]);
    in = take(in, s->text[STREET], sizeof s->text[0]);
    take(in, s->text[ARRIVAL], sizeof s->text[0]);
    r->turn++;
    if (action == 2)
        r->dismissed = 0;
    if (action == 2 || (!r->shown && !r->dismissed && !CURRENT_POPUP))
        popup_open(POPUP, 0);                           /* again: lights the screen */
    if (action == 2) {
        u32 pulses = 2;
        setting_set(MOTOR, &pulses, 4);
    }
}

/* Jumped to where the stock app loads the command number of a find-my-watch message. */
__attribute__((naked)) void command_hook(void)
{
    __asm__(
        "ldrh.w r3, [r5, #9]  \n"
        "cmp  r3, #0x4E       \n"
        "beq  1f              \n"
        "ldr  r2, =0x100D46B1 \n"                       /* stock: compares r3 next */
        "bx   r2              \n"
        "1:                   \n"
        "add  r0, r4, #11     \n"
        "bl   maps_command    \n"
        "ldr  r3, =0x100D36AD \n"                       /* done with this command */
        "bx   r3              \n"
        ".ltorg               \n");
}
