#pragma once

#include "max98357a.h"

/*
 * A tada marks arriving at the home position, and ten slow whoops go out once a
 * treat has been dispensed. The dog is old and ignored the tune, but an alarm
 * he hears, and ten whoops run a little over half a minute: long enough for him
 * to get there from wherever he was asleep. Both tunes are still in melodies.c
 * for whenever a different dog disagrees.
 *
 * The tada doubles as the short acknowledgement: it is what a move backwards
 * plays, having dispensed nothing worth singing about, and what any move driven
 * by hand plays, whether from the phone or the console, since the app screen or
 * the printed result has already said the move finished. Only a treat the
 * dispenser gives out on its own account is worth calling him in for.
 */
#define HOME_MELODY        MAX98357A_MELODY_TADA
#define HOME_MELODY_TIMES  1
#define TREAT_MELODY       MAX98357A_MELODY_WHOOP
#define TREAT_MELODY_TIMES 10
#define SHORT_MELODY       MAX98357A_MELODY_TADA
#define SHORT_MELODY_TIMES 1
#define MELODY_VOLUME_PCT  100
