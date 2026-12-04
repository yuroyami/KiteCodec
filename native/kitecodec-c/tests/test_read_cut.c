/* The read cell of an input context: a cut that a seek recovers from (#284).
 *
 * A context's cell is READY, CUT or STOP. ffkmp_fmt_cut moves it from READY to CUT, and every read
 * then answers KC_READ_CUT until a seek moves it back. ffkmp_fmt_interrupt moves it to STOP for
 * good. The cases below drive the cell through a custom-io source that can cut the context from
 * inside its own read or seek, which is where a cut from another thread lands in real use. The
 * source serves a WAV whose every sample names its own place, so a packet that came from the wrong
 * bytes differs from the packet a plain seek reads. The last case cuts from a second thread at the
 * moment a read returns, which the tsan variant checks for data races.
 */

#include "harness.h"

#include "kitecodec_helpers.h"

#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include <libavformat/avformat.h>
#include <libavutil/error.h>

/* 48 kHz stereo s16, twelve seconds, so the reads go on well past the bytes the probe kept. */
#define WAV_RATE 48000
#define WAV_CHANNELS 2
#define WAV_SECONDS 12
#define WAV_DATA (WAV_RATE * WAV_CHANNELS * 2 * WAV_SECONDS)
#define WAV_SIZE (44 + WAV_DATA)
#define MAX_PACKETS 4096

static unsigned char wav[WAV_SIZE];

static void put_le32(unsigned char *at, uint32_t v)
{
    at[0] = (unsigned char)v;
    at[1] = (unsigned char)(v >> 8);
    at[2] = (unsigned char)(v >> 16);
    at[3] = (unsigned char)(v >> 24);
}

static void make_wav(void)
{
    static const unsigned char header[44] = {
        'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'A', 'V', 'E',
        'f', 'm', 't', ' ', 16, 0, 0, 0, 1, 0, WAV_CHANNELS, 0,
        0x80, 0xBB, 0, 0, 0x00, 0xEE, 0x02, 0, 4, 0, 16, 0,
        'd', 'a', 't', 'a', 0, 0, 0, 0,
    };
    memcpy(wav, header, sizeof(header));
    put_le32(wav + 4, WAV_SIZE - 8);
    put_le32(wav + 40, WAV_DATA);
    /* Each 16-bit sample holds its own index, so no two packets carry the same bytes. */
    for (int i = 0; i < WAV_DATA / 2; i++) {
        wav[44 + 2 * i] = (unsigned char)i;
        wav[44 + 2 * i + 1] = (unsigned char)(i >> 8);
    }
}

/* The custom-io source. The context it serves is in ctx once the open returned. */
typedef struct {
    int64_t position;
    int reads;
    int seeks;
    kc_fmt_ctx *ctx;
    /* The read call (counted from 1) that cuts the context before it returns its bytes; 0 for none. */
    int cut_on_read;
    /* Cuts the context inside the next seek call, before it moves. */
    int cut_on_seek;
    /* Fails the next seek call that moves the cursor. */
    int fail_next_seek;
    /* The first seek call (counted from 1) of those that fail; 0 for none. */
    int fail_on_seek;
    /* Interrupts the context inside the read call cut_on_read, after the cut. */
    int stop_after_cut;
    /* For the threaded case: the read call that waits for the second thread's cut before it returns. */
    int wait_on_read;
    int returning;
    int cut_done;
} cut_source;

static int cut_read(void *opaque, unsigned char *buf, int len)
{
    cut_source *s = (cut_source *)opaque;
    int64_t left = WAV_SIZE - s->position;
    int n = left < len ? (int)left : len;
    int call = ++s->reads;
    if (n <= 0) return KC_IO_EOF;
    memcpy(buf, wav + s->position, (size_t)n);
    s->position += n;
    if (s->cut_on_read && call == s->cut_on_read) {
        ffkmp_fmt_cut(s->ctx);
        if (s->stop_after_cut) ffkmp_fmt_interrupt(s->ctx);
    }
    if (s->wait_on_read && call == s->wait_on_read) {
        __atomic_store_n(&s->returning, 1, __ATOMIC_RELEASE);
        while (!__atomic_load_n(&s->cut_done, __ATOMIC_ACQUIRE)) usleep(100);
    }
    return n;
}

static int64_t cut_seek(void *opaque, int64_t offset, int whence)
{
    cut_source *s = (cut_source *)opaque;
    if (whence == AVSEEK_SIZE) return WAV_SIZE;
    int64_t target = whence == SEEK_SET ? offset : whence == SEEK_CUR ? s->position + offset : WAV_SIZE + offset;
    s->seeks++;
    if (s->cut_on_seek) {
        s->cut_on_seek = 0;
        ffkmp_fmt_cut(s->ctx);
    }
    if (s->fail_next_seek) {
        s->fail_next_seek = 0;
        return KC_IO_ERR;
    }
    if (s->fail_on_seek && s->seeks >= s->fail_on_seek) return KC_IO_ERR;
    if (target < 0 || target > WAV_SIZE) return KC_IO_ERR;
    s->position = target;
    return target;
}

static kc_fmt_ctx *open_source(cut_source *s)
{
    kc_fmt_ctx *ctx = NULL;
    memset(s, 0, sizeof(*s));
    KC_EQ_INT(ffkmp_fmt_open_input_io(&ctx, s, cut_read, cut_seek, WAV_SIZE, NULL, NULL, 0, NULL, NULL), 0);
    KC_NOT_NULL(ctx);
    KC_EQ_INT(ffkmp_fmt_find_stream_info(ctx), 0);
    s->ctx = ctx;
    return ctx;
}

/* What one packet was: its time, its size and a sum of its bytes. */
typedef struct {
    int64_t pts;
    int size;
    uint32_t sum;
} packet_mark;

static packet_mark mark_of(const AVPacket *p)
{
    packet_mark m = { p->pts, p->size, 2166136261u };
    for (int i = 0; i < p->size; i++) m.sum = (m.sum ^ p->data[i]) * 16777619u;
    return m;
}

/* Reads up to limit packets into marks (when not NULL). Answers how many it read, or the first
   negative answer other than the end, in *rc. */
static int read_marks(kc_fmt_ctx *ctx, packet_mark *marks, int limit, int *rc)
{
    AVPacket *p = av_packet_alloc();
    int count = 0;
    KC_NOT_NULL(p);
    *rc = 0;
    while (count < limit) {
        int r = ffkmp_fmt_read_frame(ctx, p);
        if (r < 0) {
            *rc = r;
            break;
        }
        if (marks) marks[count] = mark_of(p);
        count++;
        av_packet_unref(p);
    }
    av_packet_free(&p);
    return count;
}

static void case_states(void)
{
    cut_source s;
    kc_fmt_ctx *ctx;

    kc_case("a new context is READY, a cut moves it to CUT once, and an interrupt moves it to STOP for good");
    ctx = open_source(&s);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_READY);
    KC_EQ_INT(ffkmp_fmt_cut(ctx), 1);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_CUT);
    KC_EQ_INT(ffkmp_fmt_cut(ctx), 0);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_CUT);
    ffkmp_fmt_interrupt(ctx);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_STOP);
    KC_EQ_INT(ffkmp_fmt_cut(ctx), 0);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_STOP);
    KC_EQ_INT(ffkmp_fmt_seek_micros(ctx, -1, 0), AVERROR_EXIT);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_STOP);
    ffkmp_fmt_close_input_io(&ctx);
    KC_EQ_INT(ffkmp_fmt_cut(NULL), 0);
    KC_EQ_INT(ffkmp_fmt_read_state(NULL), KC_READ_STATE_STOP);
}

static void case_cut_read_asks_nothing(void)
{
    cut_source s;
    kc_fmt_ctx *ctx;
    int rc;
    int before;

    kc_case("a read of a CUT context answers KC_READ_CUT and asks the source for nothing");
    ctx = open_source(&s);
    KC_EQ_INT(read_marks(ctx, NULL, 3, &rc), 3);
    KC_EQ_INT(ffkmp_fmt_cut(ctx), 1);
    before = s.reads;
    KC_EQ_INT(read_marks(ctx, NULL, 1, &rc), 0);
    KC_EQ_INT(rc, KC_READ_CUT);
    KC_EQ_INT(read_marks(ctx, NULL, 1, &rc), 0);
    KC_EQ_INT(rc, KC_READ_CUT);
    KC_EQ_INT(s.reads, before);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_CUT);
    ffkmp_fmt_close_input_io(&ctx);
}

/* Reads until a read answers KC_READ_CUT, which the source makes its read call cut_on_read do.
   Answers how many packets came before it. */
static int read_to_cut(kc_fmt_ctx *ctx, packet_mark *marks)
{
    int rc;
    int count = read_marks(ctx, marks, MAX_PACKETS, &rc);
    KC_EQ_INT(rc, KC_READ_CUT);
    return count;
}

static void case_read_after_cut_is_discarded(void)
{
    cut_source s;
    kc_fmt_ctx *ctx;
    int before;
    int rc;

    kc_case("a read whose source call returned after the cut answers KC_READ_CUT and hands out no packet");
    ctx = open_source(&s);
    s.cut_on_read = s.reads + 2;
    before = read_to_cut(ctx, NULL);
    KC_EQ_INT(s.reads, s.cut_on_read);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_CUT);
    /* The next read answers the same and does not reach the source. */
    KC_EQ_INT(read_marks(ctx, NULL, 1, &rc), 0);
    KC_EQ_INT(rc, KC_READ_CUT);
    KC_EQ_INT(s.reads, s.cut_on_read);
    kc_detail("%d packets before the cut", before);
    ffkmp_fmt_close_input_io(&ctx);
}

/* The time of the packet at index from the end of marks, which lies inside the bytes the bridge
   still holds, so the seek moves in its buffer and never calls seek_fn. */
static int64_t recent_micros(const packet_mark *marks, int count)
{
    int64_t pts = marks[count > 2 ? count - 2 : 0].pts;
    return av_rescale_q(pts, (AVRational){ 1, WAV_RATE }, AV_TIME_BASE_Q);
}

static void case_seek_recovers(void)
{
    static packet_mark before[MAX_PACKETS], after[MAX_PACKETS], plain[MAX_PACKETS];
    cut_source s, t;
    kc_fmt_ctx *ctx, *other;
    int head, tail, plain_tail, rc;
    int64_t target;

    kc_case("a seek moves a CUT context to READY, and the packets after it equal those after a plain seek");
    ctx = open_source(&s);
    s.cut_on_read = s.reads + 3;
    head = read_to_cut(ctx, before);
    KC_CHECKF(head > 2, "only %d packets before the cut", head);
    target = recent_micros(before, head);
    KC_EQ_INT(ffkmp_fmt_seek_micros(ctx, -1, target), 0);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_READY);
    tail = read_marks(ctx, after, MAX_PACKETS, &rc);
    KC_EQ_INT(rc, AVERROR_EOF);

    /* The same reads with no cut, then the same seek. */
    other = open_source(&t);
    KC_EQ_INT(read_marks(other, NULL, head, &rc), head);
    KC_EQ_INT(ffkmp_fmt_seek_micros(other, -1, target), 0);
    plain_tail = read_marks(other, plain, MAX_PACKETS, &rc);
    KC_EQ_INT(rc, AVERROR_EOF);

    KC_EQ_INT(tail, plain_tail);
    for (int i = 0; i < tail; i++) {
        KC_EQ_I64(after[i].pts, plain[i].pts);
        KC_EQ_INT(after[i].size, plain[i].size);
        KC_CHECKF(after[i].sum == plain[i].sum, "packet %d after the seek holds other bytes than after a plain seek", i);
    }
    kc_detail("%d packets before the cut, %d after the seek, seek to %lld us", head, tail, (long long)target);
    ffkmp_fmt_close_input_io(&ctx);
    ffkmp_fmt_close_input_io(&other);
}

static void case_failed_seek_keeps_cut(void)
{
    cut_source s;
    kc_fmt_ctx *ctx;
    int rc;

    kc_case("a seek whose move of the source back fails keeps the cell CUT, and the next seek recovers");
    ctx = open_source(&s);
    KC_EQ_INT(read_marks(ctx, NULL, 2, &rc), 2);
    KC_EQ_INT(ffkmp_fmt_cut(ctx), 1);
    /* The first seek call moves the source back to where the reader stands, and fails. */
    s.fail_next_seek = 1;
    KC_CHECK(ffkmp_fmt_seek_micros(ctx, -1, 1500000) < 0);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_CUT);
    KC_EQ_INT(read_marks(ctx, NULL, 1, &rc), 0);
    KC_EQ_INT(rc, KC_READ_CUT);
    KC_EQ_INT(ffkmp_fmt_seek_micros(ctx, -1, 1500000), 0);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_READY);
    KC_EQ_INT(read_marks(ctx, NULL, 1, &rc), 1);
    ffkmp_fmt_close_input_io(&ctx);

    kc_case("a seek that fails after it cleared the cut moves the cell back to CUT");
    ctx = open_source(&s);
    KC_EQ_INT(read_marks(ctx, NULL, 2, &rc), 2);
    KC_EQ_INT(ffkmp_fmt_cut(ctx), 1);
    /* The second seek call is the demuxer's, far outside the buffer, and it fails, as does every
       later one, so FFmpeg's fallback seeks fail too. */
    s.fail_on_seek = s.seeks + 2;
    KC_CHECK(ffkmp_fmt_seek_micros(ctx, -1, 9000000) < 0);
    KC_CHECK(s.seeks >= s.fail_on_seek);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_CUT);
    KC_EQ_INT(read_marks(ctx, NULL, 1, &rc), 0);
    KC_EQ_INT(rc, KC_READ_CUT);
    s.fail_on_seek = 0;
    KC_EQ_INT(ffkmp_fmt_seek_micros(ctx, -1, 9000000), 0);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_READY);
    ffkmp_fmt_close_input_io(&ctx);
}

static void case_cut_during_seek(void)
{
    cut_source s;
    kc_fmt_ctx *ctx;
    int rc;

    kc_case("a cut that lands inside a seek answers KC_READ_CUT and leaves the cell CUT");
    ctx = open_source(&s);
    KC_EQ_INT(read_marks(ctx, NULL, 2, &rc), 2);
    s.cut_on_seek = 1;
    KC_EQ_INT(ffkmp_fmt_seek_micros(ctx, -1, 1500000), KC_READ_CUT);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_CUT);
    KC_EQ_INT(ffkmp_fmt_seek_micros(ctx, -1, 1500000), 0);
    KC_EQ_INT(read_marks(ctx, NULL, 1, &rc), 1);
    ffkmp_fmt_close_input_io(&ctx);
}

static void case_stop_wins(void)
{
    cut_source s;
    kc_fmt_ctx *ctx;

    kc_case("an interrupt during a cut read answers AVERROR_EXIT, and a seek cannot clear it");
    ctx = open_source(&s);
    s.cut_on_read = s.reads + 2;
    s.stop_after_cut = 1;
    {
        int rc;
        read_marks(ctx, NULL, MAX_PACKETS, &rc);
        KC_EQ_INT(rc, AVERROR_EXIT);
    }
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_STOP);
    KC_EQ_INT(ffkmp_fmt_seek_micros(ctx, -1, 0), AVERROR_EXIT);
    KC_EQ_INT(ffkmp_fmt_seek_file(ctx, -1, 0, 0, 0, 0), AVERROR_EXIT);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_STOP);
    ffkmp_fmt_close_input_io(&ctx);
}

static void *cut_when_returning(void *opaque)
{
    cut_source *s = (cut_source *)opaque;
    while (!__atomic_load_n(&s->returning, __ATOMIC_ACQUIRE)) usleep(100);
    ffkmp_fmt_cut(s->ctx);
    __atomic_store_n(&s->cut_done, 1, __ATOMIC_RELEASE);
    return NULL;
}

static void case_cut_from_another_thread_as_a_read_returns(void)
{
    cut_source s;
    kc_fmt_ctx *ctx;
    pthread_t cutter;
    int rc;

    kc_case("a cut from a second thread that lands as a read returns discards that read, and a seek recovers");
    ctx = open_source(&s);
    s.wait_on_read = s.reads + 2;
    KC_EQ_INT(pthread_create(&cutter, NULL, cut_when_returning, &s), 0);
    read_marks(ctx, NULL, MAX_PACKETS, &rc);
    KC_EQ_INT(pthread_join(cutter, NULL), 0);
    KC_EQ_INT(rc, KC_READ_CUT);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_CUT);
    KC_EQ_INT(ffkmp_fmt_seek_micros(ctx, -1, 0), 0);
    KC_EQ_INT(ffkmp_fmt_read_state(ctx), KC_READ_STATE_READY);
    KC_CHECK(read_marks(ctx, NULL, MAX_PACKETS, &rc) > 0);
    KC_EQ_INT(rc, AVERROR_EOF);
    ffkmp_fmt_close_input_io(&ctx);
}

int main(void)
{
    kc_suite_begin("test_read_cut");
    make_wav();
    case_states();
    case_cut_read_asks_nothing();
    case_read_after_cut_is_discarded();
    case_seek_recovers();
    case_failed_seek_keeps_cut();
    case_cut_during_seek();
    case_stop_wins();
    case_cut_from_another_thread_as_a_read_returns();
    return kc_suite_end();
}
