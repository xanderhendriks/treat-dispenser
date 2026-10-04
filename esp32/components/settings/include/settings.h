#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "esp_err.h"

#ifdef __cplusplus
extern "C"
{
#endif

    typedef struct settings_store_t *settings_handle_t;

/* Feeding times the settings hold; the board ships with three */
#define SETTINGS_MAX_FEED_TIMES 3

/* Stands in for a melody when a treat is to go out in silence */
#define SETTINGS_MELODY_NONE 0xff

/* Ten whoops already run over half a minute; twenty is as long as anybody should want */
#define SETTINGS_MAX_MELODY_REPEATS 20

    typedef struct
    {
        uint8_t hour;   /* 0-23 */
        uint8_t minute; /* 0-59 */
    } settings_time_t;

    /*
     * Everything a person can change about how the dispenser behaves, as
     * opposed to how the board is wired. Kept in NVS so that it survives a
     * reset, and applied by whoever watches it with settings_set_observer().
     */
    typedef struct
    {
        settings_time_t feed_times[SETTINGS_MAX_FEED_TIMES]; /* ascending, first feed_time_count used */
        uint8_t         feed_time_count;                     /* 1 to SETTINGS_MAX_FEED_TIMES */

        bool    light_enabled;        /* the attention light comes on for a treat */
        uint8_t light_brightness_pct; /* ceiling for the light, 1-100 */

        uint8_t melody;            /* max98357a_melody_t played for a treat, or SETTINGS_MELODY_NONE */
        uint8_t melody_repeats;    /* times it plays, 1 to SETTINGS_MAX_MELODY_REPEATS */
        uint8_t melody_volume_pct; /* 0-100 */
    } settings_t;

    /**
     * Called after settings_set() has accepted and stored new settings.
     *
     * Runs in whichever task called settings_set(), with no settings lock held,
     * so it may call settings_get() itself.
     */
    typedef void (*settings_observer_t)(const settings_t *settings, void *ctx);

    /**
     * Load the stored settings, or start from the defaults.
     *
     * NVS has to be initialized already. Stored settings that fail validation,
     * or that came from an incompatible build, are ignored in favour of the
     * defaults rather than refusing to start.
     *
     * @param defaults Settings used when nothing valid is stored.
     * @param out_handle Receives the handle on success.
     * @return ESP_OK on success, ESP_ERR_INVALID_ARG for a missing argument or
     *         defaults that do not validate, ESP_ERR_NO_MEM when the handle
     *         cannot be allocated.
     */
    esp_err_t settings_init(const settings_t *defaults, settings_handle_t *out_handle);

    /**
     * Copy out the current settings.
     *
     * @param handle Settings handle.
     * @param out_settings Receives the settings.
     * @return ESP_OK on success, ESP_ERR_INVALID_ARG for a missing argument.
     */
    esp_err_t settings_get(settings_handle_t handle, settings_t *out_settings);

    /**
     * Replace the settings, store them and tell the observer.
     *
     * The feeding times are sorted into ascending order first, so the caller
     * does not have to; two the same are still refused.
     *
     * @param handle Settings handle.
     * @param settings New settings.
     * @return ESP_OK on success, ESP_ERR_INVALID_ARG for a value out of range,
     *         or an error from the NVS driver, in which case nothing changed.
     */
    esp_err_t settings_set(settings_handle_t handle, const settings_t *settings);

    /**
     * Go back to the defaults settings_init() was given, and forget what was
     * stored. The observer is told, as for settings_set().
     *
     * @param handle Settings handle.
     * @return ESP_OK on success or an error from the NVS driver.
     */
    esp_err_t settings_reset(settings_handle_t handle);

    /**
     * Check settings without applying them.
     *
     * @param settings Settings to check; the feeding times must already be
     *                 in ascending order.
     * @return ESP_OK when every field is in range and the times ascend,
     *         ESP_ERR_INVALID_ARG otherwise.
     */
    esp_err_t settings_validate(const settings_t *settings);

    /**
     * Watch for changes.
     *
     * @param handle Settings handle.
     * @param observer Called after every accepted change, or NULL to stop.
     * @param ctx Passed back to the observer.
     * @return ESP_OK on success.
     */
    esp_err_t settings_set_observer(settings_handle_t handle, settings_observer_t observer, void *ctx);

#ifdef __cplusplus
}
#endif
