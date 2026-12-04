#pragma once

#include <stdbool.h>
#include <stdint.h>

#include "driver/i2s_common.h"
#include "esp_err.h"

#ifdef __cplusplus
extern "C"
{
#endif

    typedef struct max98357a_t *max98357a_handle_t;

/* Range of max98357a_set_drive(): a pure sine up to very nearly a square wave */
#define MAX98357A_DRIVE_PCT_MIN 100
#define MAX98357A_DRIVE_PCT_MAX 1000

    typedef enum
    {
        MAX98357A_MELODY_FOR_THE_LONGEST_TIME = 0,
        MAX98357A_MELODY_TADA                 = 1,
        MAX98357A_MELODY_CLAP                 = 2,
        MAX98357A_MELODY_SQUEAK               = 3,
        MAX98357A_MELODY_WHISTLE              = 4,
        MAX98357A_MELODY_WHOOP                = 5,
        MAX98357A_MELODY_COUNT,
    } max98357a_melody_t;

    typedef struct
    {
        int bclk_gpio_num;
        int lrclk_gpio_num;
        int din_gpio_num;
        int sd_mode_gpio_num; /* -1 when not connected */

        i2s_port_t i2s_port;
    } max98357a_config_t;

    /**
     * Initialize the MAX98357A I2S amplifier driver.
     *
     * Sets up an I2S TX channel (44.1 kHz, 16 bit, stereo) and the SD_MODE
     * GPIO. The amplifier is held in shutdown until playback starts.
     *
     * @param config Driver configuration.
     * @param out_handle Receives the driver handle on success.
     * @return ESP_OK on success or an error from the I2S/GPIO drivers.
     */
    esp_err_t max98357a_init(const max98357a_config_t *config, max98357a_handle_t *out_handle);

    /**
     * Play a melody a number of times at the given volume.
     *
     * Playback runs in a background task; this function returns immediately.
     * A melody that is already playing is stopped first.
     *
     * @param handle Driver handle.
     * @param melody Melody to play.
     * @param repeat_count Number of times to play the melody (1 or more).
     * @param volume_pct Volume in percent (0-100).
     * @return ESP_OK on success, ESP_ERR_INVALID_ARG for out of range values.
     */
    esp_err_t max98357a_play(max98357a_handle_t handle, max98357a_melody_t melody, uint32_t repeat_count,
                             uint32_t volume_pct);

    /**
     * Stop playback and shut the amplifier down.
     *
     * Blocks until the playback task has finished. A no-op when nothing is
     * playing.
     *
     * @param handle Driver handle.
     * @return ESP_OK on success.
     */
    esp_err_t max98357a_stop(max98357a_handle_t handle);

    /**
     * Query whether a melody is currently playing.
     */
    esp_err_t max98357a_is_playing(max98357a_handle_t handle, bool *out_playing);

    /**
     * Set how hard the tone generator is overdriven.
     *
     * The sine is multiplied by drive_pct / 100 and then clipped back to the
     * level the volume asks for. 100 leaves a pure sine. Anything above flattens
     * the peaks, which puts more power into the speaker from the same supply
     * rail and adds odd harmonics above the note; by 1000 the wave is close to
     * square, which is about twice the power of the sine. The peak level never
     * rises, so this cannot push the amplifier any further than full volume
     * already does.
     *
     * Applies to every melody played from here on, and to one already playing
     * from its next note.
     *
     * @param handle Driver handle.
     * @param drive_pct MAX98357A_DRIVE_PCT_MIN to MAX98357A_DRIVE_PCT_MAX.
     * @return ESP_OK on success, ESP_ERR_INVALID_ARG for out of range values.
     */
    esp_err_t max98357a_set_drive(max98357a_handle_t handle, uint32_t drive_pct);

    /**
     * Read back the drive set by max98357a_set_drive().
     */
    esp_err_t max98357a_get_drive(max98357a_handle_t handle, uint32_t *out_drive_pct);

#ifdef __cplusplus
}
#endif
