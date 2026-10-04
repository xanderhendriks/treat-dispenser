#include "settings.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "esp_log.h"
#include "freertos/FreeRTOS.h"
#include "freertos/semphr.h"
#include "max98357a.h"
#include "nvs.h"

#define SETTINGS_NVS_NAMESPACE "settings"
#define SETTINGS_NVS_KEY       "user"

/* "SETT", and a version to bump whenever settings_t changes shape */
#define SETTINGS_MAGIC   0x54544553u
#define SETTINGS_VERSION 1u

/*
 * What goes into NVS. settings_t itself is not stored as it is: its padding and
 * the size of a bool are the compiler's business, and a stored blob has to read
 * back the same after a toolchain upgrade.
 */
typedef struct __attribute__((packed))
{
    uint32_t magic;
    uint32_t version;

    uint8_t feed_time_count;
    uint8_t feed_times[SETTINGS_MAX_FEED_TIMES][2];

    uint8_t light_enabled;
    uint8_t light_brightness_pct;

    uint8_t melody;
    uint8_t melody_repeats;
    uint8_t melody_volume_pct;
} settings_stored_t;

typedef struct settings_store_t
{
    settings_t current;
    settings_t defaults;

    settings_observer_t observer;
    void               *observer_ctx;

    SemaphoreHandle_t lock;
} settings_ctx_t;

static const char *TAG = "settings";

static void      settings_sort_times(settings_t *settings);
static esp_err_t settings_save(const settings_t *settings);
static esp_err_t settings_load(settings_t *out_settings);
static esp_err_t settings_erase(void);
static void      settings_notify(settings_ctx_t *ctx);
static void      settings_log(const char *what, const settings_t *settings);

esp_err_t settings_init(const settings_t *defaults, settings_handle_t *out_handle)
{
    settings_ctx_t *ctx;
    esp_err_t       err;

    if (!defaults || !out_handle || settings_validate(defaults) != ESP_OK)
    {
        return ESP_ERR_INVALID_ARG;
    }

    *out_handle = NULL;
    ctx         = calloc(1, sizeof(settings_ctx_t));
    if (!ctx)
    {
        return ESP_ERR_NO_MEM;
    }

    ctx->lock = xSemaphoreCreateMutex();
    if (!ctx->lock)
    {
        free(ctx);
        return ESP_ERR_NO_MEM;
    }

    ctx->defaults = *defaults;

    err = settings_load(&ctx->current);
    if (err == ESP_OK)
    {
        settings_log("Loaded", &ctx->current);
    }
    else
    {
        if (err != ESP_ERR_NVS_NOT_FOUND)
        {
            ESP_LOGW(TAG, "Could not load the stored settings (%s), using the defaults", esp_err_to_name(err));
        }

        ctx->current = *defaults;
        settings_log("Defaults", &ctx->current);
    }

    *out_handle = ctx;
    return ESP_OK;
}

esp_err_t settings_get(settings_handle_t handle, settings_t *out_settings)
{
    if (!handle || !out_settings)
    {
        return ESP_ERR_INVALID_ARG;
    }

    xSemaphoreTake(handle->lock, portMAX_DELAY);
    *out_settings = handle->current;
    xSemaphoreGive(handle->lock);

    return ESP_OK;
}

esp_err_t settings_set(settings_handle_t handle, const settings_t *settings)
{
    settings_t sorted;
    esp_err_t  err;

    if (!handle || !settings)
    {
        return ESP_ERR_INVALID_ARG;
    }

    sorted = *settings;
    settings_sort_times(&sorted);

    err = settings_validate(&sorted);
    if (err != ESP_OK)
    {
        return err;
    }

    /* Stored before it is applied, so a board that resets straight after comes back the way it was left */
    xSemaphoreTake(handle->lock, portMAX_DELAY);

    err = settings_save(&sorted);
    if (err == ESP_OK)
    {
        handle->current = sorted;
    }

    xSemaphoreGive(handle->lock);

    if (err != ESP_OK)
    {
        ESP_LOGE(TAG, "Failed to store the settings (%s)", esp_err_to_name(err));
        return err;
    }

    settings_log("Changed", &sorted);
    settings_notify(handle);

    return ESP_OK;
}

esp_err_t settings_reset(settings_handle_t handle)
{
    esp_err_t err;

    if (!handle)
    {
        return ESP_ERR_INVALID_ARG;
    }

    xSemaphoreTake(handle->lock, portMAX_DELAY);

    err = settings_erase();
    if (err == ESP_OK || err == ESP_ERR_NVS_NOT_FOUND)
    {
        handle->current = handle->defaults;
        err             = ESP_OK;
    }

    xSemaphoreGive(handle->lock);

    if (err != ESP_OK)
    {
        ESP_LOGE(TAG, "Failed to forget the stored settings (%s)", esp_err_to_name(err));
        return err;
    }

    settings_log("Reset to", &handle->defaults);
    settings_notify(handle);

    return ESP_OK;
}

esp_err_t settings_validate(const settings_t *settings)
{
    if (!settings)
    {
        return ESP_ERR_INVALID_ARG;
    }

    if (settings->feed_time_count == 0 || settings->feed_time_count > SETTINGS_MAX_FEED_TIMES)
    {
        return ESP_ERR_INVALID_ARG;
    }

    for (size_t i = 0; i < settings->feed_time_count; i++)
    {
        const settings_time_t *time = &settings->feed_times[i];

        if (time->hour > 23 || time->minute > 59)
        {
            return ESP_ERR_INVALID_ARG;
        }

        /* Strictly ascending, which also rules out the same time twice: one alarm cannot fire twice */
        if (i > 0)
        {
            const settings_time_t *prev = &settings->feed_times[i - 1];

            if (time->hour * 60 + time->minute <= prev->hour * 60 + prev->minute)
            {
                return ESP_ERR_INVALID_ARG;
            }
        }
    }

    if (settings->light_brightness_pct == 0 || settings->light_brightness_pct > 100)
    {
        return ESP_ERR_INVALID_ARG;
    }

    if (settings->melody != SETTINGS_MELODY_NONE && settings->melody >= MAX98357A_MELODY_COUNT)
    {
        return ESP_ERR_INVALID_ARG;
    }

    if (settings->melody_repeats == 0 || settings->melody_repeats > SETTINGS_MAX_MELODY_REPEATS)
    {
        return ESP_ERR_INVALID_ARG;
    }

    if (settings->melody_volume_pct > 100)
    {
        return ESP_ERR_INVALID_ARG;
    }

    return ESP_OK;
}

esp_err_t settings_set_observer(settings_handle_t handle, settings_observer_t observer, void *ctx)
{
    if (!handle)
    {
        return ESP_ERR_INVALID_ARG;
    }

    xSemaphoreTake(handle->lock, portMAX_DELAY);
    handle->observer     = observer;
    handle->observer_ctx = ctx;
    xSemaphoreGive(handle->lock);

    return ESP_OK;
}

/* Three entries at most, so a plain insertion sort; times out of range are left for validation to catch */
static void settings_sort_times(settings_t *settings)
{
    size_t count = settings->feed_time_count;

    if (count > SETTINGS_MAX_FEED_TIMES)
    {
        return;
    }

    for (size_t i = 1; i < count; i++)
    {
        settings_time_t key = settings->feed_times[i];
        size_t          j   = i;

        while (j > 0 &&
               settings->feed_times[j - 1].hour * 60 + settings->feed_times[j - 1].minute > key.hour * 60 + key.minute)
        {
            settings->feed_times[j] = settings->feed_times[j - 1];
            j--;
        }

        settings->feed_times[j] = key;
    }
}

static void settings_notify(settings_ctx_t *ctx)
{
    settings_observer_t observer;
    void               *observer_ctx;
    settings_t          current;

    xSemaphoreTake(ctx->lock, portMAX_DELAY);
    observer     = ctx->observer;
    observer_ctx = ctx->observer_ctx;
    current      = ctx->current;
    xSemaphoreGive(ctx->lock);

    if (observer)
    {
        observer(&current, observer_ctx);
    }
}

static esp_err_t settings_save(const settings_t *settings)
{
    settings_stored_t stored = {0};
    nvs_handle_t      nvs;
    esp_err_t         err;

    stored.magic                = SETTINGS_MAGIC;
    stored.version              = SETTINGS_VERSION;
    stored.feed_time_count      = settings->feed_time_count;
    stored.light_enabled        = settings->light_enabled ? 1 : 0;
    stored.light_brightness_pct = settings->light_brightness_pct;
    stored.melody               = settings->melody;
    stored.melody_repeats       = settings->melody_repeats;
    stored.melody_volume_pct    = settings->melody_volume_pct;

    for (size_t i = 0; i < SETTINGS_MAX_FEED_TIMES; i++)
    {
        stored.feed_times[i][0] = settings->feed_times[i].hour;
        stored.feed_times[i][1] = settings->feed_times[i].minute;
    }

    err = nvs_open(SETTINGS_NVS_NAMESPACE, NVS_READWRITE, &nvs);
    if (err != ESP_OK)
    {
        return err;
    }

    err = nvs_set_blob(nvs, SETTINGS_NVS_KEY, &stored, sizeof(stored));
    if (err == ESP_OK)
    {
        err = nvs_commit(nvs);
    }

    nvs_close(nvs);
    return err;
}

static esp_err_t settings_load(settings_t *out_settings)
{
    settings_stored_t stored;
    settings_t        loaded = {0};
    nvs_handle_t      nvs;
    size_t            length = sizeof(stored);
    esp_err_t         err;

    err = nvs_open(SETTINGS_NVS_NAMESPACE, NVS_READONLY, &nvs);
    if (err != ESP_OK)
    {
        return err;
    }

    err = nvs_get_blob(nvs, SETTINGS_NVS_KEY, &stored, &length);
    nvs_close(nvs);

    if (err != ESP_OK)
    {
        return err;
    }

    if (length != sizeof(stored) || stored.magic != SETTINGS_MAGIC || stored.version != SETTINGS_VERSION)
    {
        return ESP_ERR_INVALID_VERSION;
    }

    loaded.feed_time_count      = stored.feed_time_count;
    loaded.light_enabled        = stored.light_enabled != 0;
    loaded.light_brightness_pct = stored.light_brightness_pct;
    loaded.melody               = stored.melody;
    loaded.melody_repeats       = stored.melody_repeats;
    loaded.melody_volume_pct    = stored.melody_volume_pct;

    for (size_t i = 0; i < SETTINGS_MAX_FEED_TIMES; i++)
    {
        loaded.feed_times[i].hour   = stored.feed_times[i][0];
        loaded.feed_times[i].minute = stored.feed_times[i][1];
    }

    /* A blob that reads back but makes no sense is treated like one from another build */
    if (settings_validate(&loaded) != ESP_OK)
    {
        return ESP_ERR_INVALID_STATE;
    }

    *out_settings = loaded;
    return ESP_OK;
}

static esp_err_t settings_erase(void)
{
    nvs_handle_t nvs;
    esp_err_t    err;

    err = nvs_open(SETTINGS_NVS_NAMESPACE, NVS_READWRITE, &nvs);
    if (err != ESP_OK)
    {
        return err;
    }

    err = nvs_erase_key(nvs, SETTINGS_NVS_KEY);
    if (err == ESP_OK)
    {
        err = nvs_commit(nvs);
    }

    nvs_close(nvs);
    return err;
}

static void settings_log(const char *what, const settings_t *settings)
{
    char times[SETTINGS_MAX_FEED_TIMES * 7 + 1] = "";
    int  used                                   = 0;

    for (size_t i = 0; i < settings->feed_time_count && i < SETTINGS_MAX_FEED_TIMES; i++)
    {
        used += snprintf(times + used, sizeof(times) - used, "%s%02u:%02u", i ? ", " : "",
                         (unsigned) settings->feed_times[i].hour, (unsigned) settings->feed_times[i].minute);
    }

    if (settings->melody == SETTINGS_MELODY_NONE)
    {
        ESP_LOGI(TAG, "%s: feeding at %s, light %s at %u%%, no melody", what, times,
                 settings->light_enabled ? "on" : "off", (unsigned) settings->light_brightness_pct);
    }
    else
    {
        ESP_LOGI(TAG, "%s: feeding at %s, light %s at %u%%, melody %u x%u at %u%%", what, times,
                 settings->light_enabled ? "on" : "off", (unsigned) settings->light_brightness_pct,
                 (unsigned) settings->melody, (unsigned) settings->melody_repeats,
                 (unsigned) settings->melody_volume_pct);
    }
}
