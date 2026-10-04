#pragma once

#include <stdbool.h>
#include <stdint.h>

#include "driver/ledc.h"
#include "esp_err.h"

#ifdef __cplusplus
extern "C"
{
#endif

    typedef struct beacon_t *beacon_handle_t;

    typedef struct
    {
        int gpio_num; /* gate of the low side MOSFET switching the LEDs */

        ledc_timer_t   pwm_timer;
        ledc_channel_t pwm_channel;
        uint32_t       pwm_frequency_hz; /* 0 selects the 10 kHz default */

        /*
         * Ceiling for the pattern, in percent of perceived brightness. The
         * ballast resistor sets the LED current; this only trims how hard the
         * pattern pushes it. 0 selects 100.
         */
        uint32_t brightness_pct;

        uint32_t task_stack_size; /* 0 selects the default */
        uint32_t task_priority;   /* 0 selects the default */
    } beacon_config_t;

    typedef struct
    {
        bool     running;      /* the attention pattern or a blink is playing */
        uint32_t remaining_ms; /* time left on it, 0 when nothing is running */
        uint32_t level_pct;    /* perceived brightness being shown right now */
    } beacon_state_t;

    /**
     * Initialize the attention light.
     *
     * Sets up one LEDC timer and channel on the gate pin and starts the task
     * that plays the pattern. The light is left off.
     *
     * @param config Light configuration.
     * @param out_handle Receives the handle on success.
     * @return ESP_OK on success, ESP_ERR_INVALID_ARG for a missing handle or a
     *         ceiling above 100, ESP_ERR_NO_MEM when the task or handle cannot
     *         be allocated, or an error from the LEDC driver.
     */
    esp_err_t beacon_init(const beacon_config_t *config, beacon_handle_t *out_handle);

    /**
     * Play the attention pattern.
     *
     * Snaps the light on, holds it there for a moment and then flashes in an
     * irregular pattern until the duration is up, when it fades out. Calling this
     * while a pattern is already running starts it over from the snap, so a
     * second treat gets a second bid for attention. Returns at once; the
     * pattern plays in its own task.
     *
     * @param handle Light handle.
     * @param duration_ms How long to keep it up, fade-out included.
     * @return ESP_OK on success, ESP_ERR_INVALID_ARG for a zero duration.
     */
    esp_err_t beacon_start(beacon_handle_t handle, uint32_t duration_ms);

    /**
     * Flash the light a few times and stop.
     *
     * An acknowledgement rather than a bid for attention: plain even flashes,
     * no snap, no hold and no fade, over in a fraction of a second. It is what
     * a command that gives nothing out gets, so that pressing a button in the
     * app is visible at the dispenser without calling the dog over to a drum
     * that has dropped nothing. Replaces whatever the light was doing, and like
     * beacon_start() it returns at once.
     *
     * @param handle Light handle.
     * @param flashes How many flashes, 1 to 10.
     * @return ESP_OK on success, ESP_ERR_INVALID_ARG for a count outside that.
     */
    esp_err_t beacon_blink(beacon_handle_t handle, uint32_t flashes);

    /**
     * Take the light down.
     *
     * A running pattern is cut to its fade-out; a blink or a steady level is
     * switched off. Does nothing when the light is already off.
     *
     * @param handle Light handle.
     * @return ESP_OK on success.
     */
    esp_err_t beacon_stop(beacon_handle_t handle);

    /**
     * Hold the light at a steady level.
     *
     * Meant for checking the wiring and measuring the LED current: it ends any
     * running pattern and stays put until beacon_stop() or the next
     * beacon_start(). The ceiling from the configuration does not apply.
     *
     * @param handle Light handle.
     * @param level_pct Perceived brightness in percent, 0 switches off.
     * @return ESP_OK on success, ESP_ERR_INVALID_ARG above 100.
     */
    esp_err_t beacon_set_level(beacon_handle_t handle, uint32_t level_pct);

    /**
     * Change the ceiling the pattern and the blink are scaled to.
     *
     * Takes effect on the next tick, so a pattern already running dims or
     * brightens where it is rather than starting over.
     *
     * @param handle Light handle.
     * @param brightness_pct Perceived brightness in percent, 1 to 100.
     * @return ESP_OK on success, ESP_ERR_INVALID_ARG outside that range.
     */
    esp_err_t beacon_set_brightness(beacon_handle_t handle, uint32_t brightness_pct);

    /**
     * Report what the light is doing.
     *
     * @param handle Light handle.
     * @param out_state Receives the state.
     * @return ESP_OK on success.
     */
    esp_err_t beacon_get_state(beacon_handle_t handle, beacon_state_t *out_state);

#ifdef __cplusplus
}
#endif
