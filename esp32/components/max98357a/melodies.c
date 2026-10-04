#include "melodies.h"

/* Note frequencies in Hz */
#define NOTE_G4  392
#define NOTE_AS4 466 /* Bb4 */
#define NOTE_C5  523
#define NOTE_D5  587
#define NOTE_DS5 622 /* Eb5 */
#define NOTE_E5  659
#define NOTE_G5  784

/* Upper octaves, used by the attention sounds rather than by the two tunes */
#define NOTE_D6 1175
#define NOTE_E6 1319
#define NOTE_G6 1568
#define NOTE_A6 1760
#define NOTE_B6 1976
#define NOTE_C7 2093
#define NOTE_D7 2349
#define NOTE_E7 2637

/* Base durations at 92 BPM (quarter note = 652 ms) */
#define EIGHTH         326
#define QUARTER        652
#define DOTTED_QUARTER 978
#define HALF           1304

/*
 * Intro hook of "The Longest Time" (Billy Joel), key of Eb major, notated an
 * octave above the lead vocal so it carries on a small speaker. Pitches and
 * rhythm verified against the published sheet music and a MIDI transcription:
 * "Whoa oh oh oh" = Eb D Eb C, "for the long-est time" = D C D C Bb, and the
 * final "time" resolves up to Eb.
 *
 * The closing note is held for two beats rather than the three the sheet music
 * gives it, which squares the last bar off at four beats like every other one.
 * The hook is played back to back to mark a dispensed treat, and an odd bar at
 * the seam makes each repeat come in off the beat.
 */
static const melody_note_t s_for_the_longest_time_notes[] = {
    {NOTE_DS5, HALF, 0},           /* Whoa    */
    {NOTE_D5, QUARTER, 0},         /* oh      */
    {NOTE_DS5, QUARTER, 0},        /* oh      */
    {NOTE_C5, DOTTED_QUARTER, 0},  /* oh      */
    {0, EIGHTH, 0},                /* (rest)  */
    {NOTE_D5, EIGHTH, 0},          /* for     */
    {NOTE_C5, EIGHTH, 0},          /* the     */
    {NOTE_D5, EIGHTH, 0},          /* long    */
    {NOTE_C5, EIGHTH, 0},          /* est     */
    {NOTE_AS4, DOTTED_QUARTER, 0}, /* time    */
    {0, EIGHTH, 0},                /* (rest)  */
    {NOTE_D5, QUARTER, 0},         /* Whoa    */
    {NOTE_DS5, QUARTER, 0},        /* oh      */
    {NOTE_C5, DOTTED_QUARTER, 0},  /* oh      */
    {0, EIGHTH, 0},                /* (rest)  */
    {NOTE_D5, EIGHTH, 0},          /* for     */
    {NOTE_C5, EIGHTH, 0},          /* the     */
    {NOTE_D5, EIGHTH, 0},          /* long    */
    {NOTE_C5, EIGHTH, 0},          /* est     */
    {NOTE_DS5, HALF, 0},           /* time    */
    {0, HALF, 0},                  /* (rest)  */
};

/*
 * A tada flourish: a quick run up a C major triad onto a held fifth. Short
 * enough to sit under a second, which is all the acknowledgement that reaching
 * the home position needs.
 */
static const melody_note_t s_tada_notes[] = {
    {NOTE_G4, 110, 0}, /* ta   */
    {NOTE_C5, 110, 0}, /*      */
    {NOTE_E5, 110, 0}, /*      */
    {NOTE_G5, 620, 0}, /* daa  */
    {0, 120, 0},       /* (rest) */
};

/*
 * Attention sounds.
 *
 * A tune is the wrong shape for fetching an old dog, which is why clapping
 * works and Billy Joel does not. A clap is a sharp onset, repeated a few times,
 * in a band he can still hear, so these three are built out of short bursts
 * rather than sustained notes and stay between 1 and 2.6 kHz: high enough to
 * cut through room noise and to come out of a speaker this small, low enough to
 * sit under the top of the range, which is the part an ageing dog loses first.
 *
 * The envelope belongs to the driver: 5 ms of attack and up to 30 ms of
 * release, the release clamped to half the note. Nothing here can slur, so
 * every note below about 60 ms lands as a pulse. These are written to use that
 * rather than fight it - a glide is a ladder of pulses, which comes out closer
 * to a chirp than to a whistle and carries better for it.
 */

/*
 * Claps in the pattern a person actually uses across a room: a pair, a beat of
 * nothing, then a run of three. The uneven grouping is the point - a steady
 * train of identical claps is the easiest thing in the world to stop hearing.
 *
 * One clap is a burst falling E7-A6-D6 inside 50 ms. No single sine sounds like
 * a clap, but dropping the pitch that far that fast within the one transient
 * reads as a thwack rather than as a beep.
 */
static const melody_note_t s_clap_notes[] = {
    {NOTE_E7, 12, 0}, /* clap   */
    {NOTE_A6, 12, 0}, /*        */
    {NOTE_D6, 26, 0}, /*        */
    {0, 140, 0},      /* (rest) */
    {NOTE_E7, 12, 0}, /* clap   */
    {NOTE_A6, 12, 0}, /*        */
    {NOTE_D6, 26, 0}, /*        */
    {0, 450, 0},      /* (rest) */
    {NOTE_E7, 12, 0}, /* clap   */
    {NOTE_A6, 12, 0}, /*        */
    {NOTE_D6, 26, 0}, /*        */
    {0, 140, 0},      /* (rest) */
    {NOTE_E7, 12, 0}, /* clap   */
    {NOTE_A6, 12, 0}, /*        */
    {NOTE_D6, 26, 0}, /*        */
    {0, 140, 0},      /* (rest) */
    {NOTE_E7, 12, 0}, /* clap   */
    {NOTE_A6, 12, 0}, /*        */
    {NOTE_D6, 26, 0}, /*        */
    {0, 900, 0},      /* (rest) */
};

/*
 * Squeaky toy: a fast run up and straight back down, twice, the second squeeze
 * shorter and higher than the first the way a real one goes. The pulsing of the
 * short steps is what sells it, since a squeaker is ragged rather than smooth.
 */
static const melody_note_t s_squeak_notes[] = {
    {NOTE_E6, 30, 0}, /* squee  */
    {NOTE_G6, 26, 0}, /*        */
    {NOTE_B6, 26, 0}, /*        */
    {NOTE_D7, 40, 0}, /* -ee    */
    {NOTE_C7, 26, 0}, /*        */
    {NOTE_G6, 30, 0}, /* -k     */
    {0, 90, 0},       /* (rest) */
    {NOTE_G6, 26, 0}, /* squee  */
    {NOTE_B6, 26, 0}, /*        */
    {NOTE_D7, 26, 0}, /*        */
    {NOTE_E7, 45, 0}, /* -ee    */
    {NOTE_C7, 30, 0}, /* -k     */
    {0, 700, 0},      /* (rest) */
};

/*
 * The two-tone recall whistle, the one that means come here: a ladder up to a
 * held top note, twice, with the second held longer. Handlers call a dog in on
 * a rising contour and settle him on a falling one, so this one only ever goes
 * up.
 */
static const melody_note_t s_whistle_notes[] = {
    {NOTE_D6, 26, 0},  /* wh     */
    {NOTE_G6, 26, 0},  /*        */
    {NOTE_B6, 26, 0},  /*        */
    {NOTE_C7, 200, 0}, /* -eet   */
    {0, 130, 0},       /* (rest) */
    {NOTE_D6, 26, 0},  /* wh     */
    {NOTE_G6, 26, 0},  /*        */
    {NOTE_B6, 26, 0},  /*        */
    {NOTE_C7, 300, 0}, /* -eet   */
    {0, 800, 0},       /* (rest) */
};

/*
 * The slow whoop of a fire alarm: one long sweep up, then straight back to the
 * bottom to do it again. A sounder sweeps 500 Hz to 1200 Hz over three and a
 * half seconds, and this keeps that shape and that timing but carries it an
 * octave up, where a speaker this size is actually loud and an old dog still
 * hears well. For the textbook tone instead, put 500 and 1200 back.
 *
 * This is the one sound here that has to be smooth rather than pulsed, so it
 * leans on the driver's sweep: one note, not a ladder of them.
 */
static const melody_note_t s_whoop_notes[] = {
    {700, 3500, 1700}, /* whoooop */
    {0, 100, 0},       /* (rest)  */
};

static const melody_t s_melodies[MAX98357A_MELODY_COUNT] = {
    [MAX98357A_MELODY_FOR_THE_LONGEST_TIME] =
        {
            .notes      = s_for_the_longest_time_notes,
            .note_count = sizeof(s_for_the_longest_time_notes) / sizeof(s_for_the_longest_time_notes[0]),
        },
    [MAX98357A_MELODY_TADA] =
        {
            .notes      = s_tada_notes,
            .note_count = sizeof(s_tada_notes) / sizeof(s_tada_notes[0]),
        },
    [MAX98357A_MELODY_CLAP] =
        {
            .notes      = s_clap_notes,
            .note_count = sizeof(s_clap_notes) / sizeof(s_clap_notes[0]),
        },
    [MAX98357A_MELODY_SQUEAK] =
        {
            .notes      = s_squeak_notes,
            .note_count = sizeof(s_squeak_notes) / sizeof(s_squeak_notes[0]),
        },
    [MAX98357A_MELODY_WHISTLE] =
        {
            .notes      = s_whistle_notes,
            .note_count = sizeof(s_whistle_notes) / sizeof(s_whistle_notes[0]),
        },
    [MAX98357A_MELODY_WHOOP] =
        {
            .notes      = s_whoop_notes,
            .note_count = sizeof(s_whoop_notes) / sizeof(s_whoop_notes[0]),
        },
};

const melody_t *melody_get(max98357a_melody_t melody)
{
    if (melody >= MAX98357A_MELODY_COUNT)
    {
        return NULL;
    }

    return &s_melodies[melody];
}
