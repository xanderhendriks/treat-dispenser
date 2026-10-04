#include "beacon.h"

#include <math.h>
#include <stdlib.h>

#include "esp_log.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/semphr.h"
#include "freertos/task.h"

#define BEACON_DEFAULT_STACK_SIZE 3072
#define BEACON_DEFAULT_PRIORITY   4

/*
 * 12 bits at 10 kHz: high enough that nothing flickers or whines, low enough
 * that the ballast resistor and the gate wiring never see fast edges, and the
 * LEDC clock divider still lands comfortably above one.
 */
#define BEACON_PWM_RESOLUTION      LEDC_TIMER_12_BIT
#define BEACON_PWM_MAX_DUTY        ((1U << BEACON_PWM_RESOLUTION) - 1)
#define BEACON_PWM_DEFAULT_FREQ_HZ 10000

/* The eye sees roughly the 2.2th root of the light, so the duty is the 2.2th power of the level asked for */
#define BEACON_GAMMA 2.2f

/*
 * The pattern is written for a dog rather than a person. Attention comes from
 * contrast and onset, so it starts with a snap to full rather than a swell,
 * holds there long enough to register, and then flashes for the rest of its
 * time. It used to give up flashing after a few seconds and settle into a slow
 * breathe; the dog stopped looking at about the same moment, so now the
 * flashing is the whole pattern.
 *
 * The flashing is deliberately irregular. A fixed rhythm is a rhythm to be
 * slept through, and five minutes is far too long to hold attention with one.
 * Time is cut into slots, and each slot's number decides how many flashes it
 * holds, how long they are, how far apart, and where in the slot the burst
 * falls, so no two slots look alike and no two runs of the pattern do either.
 */
#define BEACON_SNAP_MS     200
#define BEACON_HOLD_MS     800
#define BEACON_FADE_OUT_MS 1000

#define BEACON_SNAP_END_MS (BEACON_SNAP_MS)
#define BEACON_HOLD_END_MS (BEACON_SNAP_END_MS + BEACON_HOLD_MS)

/* One slot of flashing, and the range each of its four dice can land in */
#define BEACON_SLOT_MS      900
#define BEACON_FLASH_MIN    1
#define BEACON_FLASH_MAX    3
#define BEACON_ON_MIN_MS    60
#define BEACON_ON_MAX_MS    130
#define BEACON_GAP_MIN_MS   70
#define BEACON_GAP_MAX_MS   150
#define BEACON_BURST_MAX_MS (BEACON_FLASH_MAX * BEACON_ON_MAX_MS + (BEACON_FLASH_MAX - 1) * BEACON_GAP_MAX_MS)

/* The longest burst still has to fit in its slot, leaving room to be moved about within it */
_Static_assert(BEACON_BURST_MAX_MS < BEACON_SLOT_MS, "a burst has to fit inside its slot");

/*
 * A blink is the opposite of the pattern: a couple of plain flashes that say
 * the dispenser heard you, over in well under a second and with nothing in them
 * to draw a dog across the room. Long enough on to read as deliberate rather
 * than as a glitch, and the gap a little longer than the flash so two of them
 * count as two.
 */
#define BEACON_BLINK_ON_MS  120
#define BEACON_BLINK_OFF_MS 140
#define BEACON_BLINK_MAX    10

/* Fast enough that the snap and the pulse edges land where they should, slow enough to cost nothing */
#define BEACON_TICK_MS      10
#define BEACON_IDLE_TICK_MS 100

typedef enum
{
    BEACON_MODE_OFF = 0,
    BEACON_MODE_PATTERN, /* playing the attention pattern against a deadline */
    BEACON_MODE_BLINK,   /* counting out a few plain flashes and stopping */
    BEACON_MODE_STEADY,  /* holding a level for a bench check */
} beacon_mode_t;

typedef struct beacon_t
{
    ledc_mode_t    pwm_mode;
    ledc_channel_t pwm_channel;
    uint32_t       brightness_pct;

    beacon_mode_t mode;
    uint32_t      seed;        /* picked afresh per run, so two dispenses do not flash alike */
    int64_t       start_us;    /* when the running pattern began */
    int64_t       deadline_us; /* when it is to be dark again */
    uint32_t      steady_pct;  /* level held in BEACON_MODE_STEADY */
    uint32_t      level_pct;   /* what was last written to the pin, for reporting */

    SemaphoreHandle_t lock;
    TaskHandle_t      task;
} beacon_ctx_t;

static const char *TAG = "beacon";

static esp_err_t beacon_init_pwm(const beacon_config_t *config, ledc_mode_t mode);
static void      beacon_task(void *arg);
static uint32_t  beacon_pattern_level(const beacon_ctx_t *ctx, int64_t now_us);
static bool      beacon_flash_on(const beacon_ctx_t *ctx, uint32_t flash_ms);
static uint32_t  beacon_mix(uint32_t value);
static void      beacon_write_level(beacon_ctx_t *ctx, uint32_t level_pct);

esp_err_t beacon_init(const beacon_config_t *config, beacon_handle_t *out_handle)
{
    esp_err_t     err;
    beacon_ctx_t *ctx;

    if (!config || !out_handle || config->brightness_pct > 100)
    {
        return ESP_ERR_INVALID_ARG;
    }

    *out_handle = NULL;
    ctx         = calloc(1, sizeof(beacon_ctx_t));
    if (!ctx)
    {
        return ESP_ERR_NO_MEM;
    }

    ctx->pwm_mode       = LEDC_LOW_SPEED_MODE;
    ctx->pwm_channel    = config->pwm_channel;
    ctx->brightness_pct = config->brightness_pct ? config->brightness_pct : 100;
    ctx->mode           = BEACON_MODE_OFF;

    ctx->lock = xSemaphoreCreateMutex();
    if (!ctx->lock)
    {
        free(ctx);
        return ESP_ERR_NO_MEM;
    }

    err = beacon_init_pwm(config, ctx->pwm_mode);
    if (err != ESP_OK)
    {
        vSemaphoreDelete(ctx->lock);
        free(ctx);
        return err;
    }

    beacon_write_level(ctx, 0);

    if (xTaskCreate(beacon_task, "beacon",
                    config->task_stack_size ? config->task_stack_size : BEACON_DEFAULT_STACK_SIZE, ctx,
                    config->task_priority ? (UBaseType_t) config->task_priority : BEACON_DEFAULT_PRIORITY,
                    &ctx->task) != pdPASS)
    {
        vSemaphoreDelete(ctx->lock);
        free(ctx);
        return ESP_ERR_NO_MEM;
    }

    ESP_LOGI(TAG, "Initialized (gate on GPIO%d, ceiling %u%%)", config->gpio_num, (unsigned) ctx->brightness_pct);

    *out_handle = ctx;
    return ESP_OK;
}

esp_err_t beacon_start(beacon_handle_t handle, uint32_t duration_ms)
{
    if (!handle || duration_ms == 0)
    {
        return ESP_ERR_INVALID_ARG;
    }

    xSemaphoreTake(handle->lock, portMAX_DELAY);

    handle->mode        = BEACON_MODE_PATTERN;
    handle->start_us    = esp_timer_get_time();
    handle->seed        = (uint32_t) handle->start_us;
    handle->deadline_us = handle->start_us + (int64_t) duration_ms * 1000;

    xSemaphoreGive(handle->lock);

    ESP_LOGI(TAG, "Attention pattern up for %u ms", (unsigned) duration_ms);

    return ESP_OK;
}

esp_err_t beacon_blink(beacon_handle_t handle, uint32_t flashes)
{
    if (!handle || flashes == 0 || flashes > BEACON_BLINK_MAX)
    {
        return ESP_ERR_INVALID_ARG;
    }

    xSemaphoreTake(handle->lock, portMAX_DELAY);

    handle->mode        = BEACON_MODE_BLINK;
    handle->start_us    = esp_timer_get_time();
    handle->deadline_us = handle->start_us + (int64_t) flashes * (BEACON_BLINK_ON_MS + BEACON_BLINK_OFF_MS) * 1000;

    xSemaphoreGive(handle->lock);

    ESP_LOGI(TAG, "Blinking %u times", (unsigned) flashes);

    return ESP_OK;
}

esp_err_t beacon_stop(beacon_handle_t handle)
{
    if (!handle)
    {
        return ESP_ERR_INVALID_ARG;
    }

    xSemaphoreTake(handle->lock, portMAX_DELAY);

    switch (handle->mode)
    {
        case BEACON_MODE_PATTERN:
        {
            /* Pull the deadline in rather than cutting the light, so it goes out the way it always does */
            int64_t fade_end_us = esp_timer_get_time() + (int64_t) BEACON_FADE_OUT_MS * 1000;

            if (handle->deadline_us > fade_end_us)
            {
                handle->deadline_us = fade_end_us;
            }
            break;
        }

        /* Nothing to fade: a blink is short and plain, so it simply stops */
        case BEACON_MODE_BLINK:
        case BEACON_MODE_STEADY:
            handle->mode = BEACON_MODE_OFF;
            break;

        default:
            break;
    }

    xSemaphoreGive(handle->lock);

    return ESP_OK;
}

esp_err_t beacon_set_level(beacon_handle_t handle, uint32_t level_pct)
{
    if (!handle || level_pct > 100)
    {
        return ESP_ERR_INVALID_ARG;
    }

    xSemaphoreTake(handle->lock, portMAX_DELAY);

    handle->mode       = level_pct ? BEACON_MODE_STEADY : BEACON_MODE_OFF;
    handle->steady_pct = level_pct;

    xSemaphoreGive(handle->lock);

    return ESP_OK;
}

esp_err_t beacon_set_brightness(beacon_handle_t handle, uint32_t brightness_pct)
{
    if (!handle || brightness_pct == 0 || brightness_pct > 100)
    {
        return ESP_ERR_INVALID_ARG;
    }

    xSemaphoreTake(handle->lock, portMAX_DELAY);
    handle->brightness_pct = brightness_pct;
    xSemaphoreGive(handle->lock);

    return ESP_OK;
}

esp_err_t beacon_get_state(beacon_handle_t handle, beacon_state_t *out_state)
{
    if (!handle || !out_state)
    {
        return ESP_ERR_INVALID_ARG;
    }

    xSemaphoreTake(handle->lock, portMAX_DELAY);

    out_state->running      = handle->mode == BEACON_MODE_PATTERN || handle->mode == BEACON_MODE_BLINK;
    out_state->remaining_ms = 0;
    out_state->level_pct    = handle->level_pct;

    if (out_state->running)
    {
        int64_t remaining_us = handle->deadline_us - esp_timer_get_time();

        out_state->remaining_ms = remaining_us > 0 ? (uint32_t) (remaining_us / 1000) : 0;
    }

    xSemaphoreGive(handle->lock);

    return ESP_OK;
}

static esp_err_t beacon_init_pwm(const beacon_config_t *config, ledc_mode_t mode)
{
    esp_err_t err;
    uint32_t  frequency_hz = config->pwm_frequency_hz ? config->pwm_frequency_hz : BEACON_PWM_DEFAULT_FREQ_HZ;

    ledc_timer_config_t timer_config = {
        .speed_mode      = mode,
        .duty_resolution = BEACON_PWM_RESOLUTION,
        .timer_num       = config->pwm_timer,
        .freq_hz         = frequency_hz,
        .clk_cfg         = LEDC_AUTO_CLK,
    };

    err = ledc_timer_config(&timer_config);
    if (err != ESP_OK)
    {
        ESP_LOGE(TAG, "Failed to configure LEDC timer (%s)", esp_err_to_name(err));
        return err;
    }

    ledc_channel_config_t channel_config = {
        .gpio_num   = config->gpio_num,
        .speed_mode = mode,
        .channel    = config->pwm_channel,
        .intr_type  = LEDC_INTR_DISABLE,
        .timer_sel  = config->pwm_timer,
        .duty       = 0,
        .hpoint     = 0,
    };

    err = ledc_channel_config(&channel_config);
    if (err != ESP_OK)
    {
        ESP_LOGE(TAG, "Failed to configure LEDC channel (%s)", esp_err_to_name(err));
        return err;
    }

    return ESP_OK;
}

/*
 * The pattern is a function of elapsed time alone, worked out afresh on every
 * tick, so there is no phase state to get out of step and a restart is nothing
 * more than moving the start time.
 */
static void beacon_task(void *arg)
{
    beacon_ctx_t *ctx = arg;

    for (;;)
    {
        uint32_t level_pct;
        uint32_t tick_ms = BEACON_IDLE_TICK_MS;

        xSemaphoreTake(ctx->lock, portMAX_DELAY);

        switch (ctx->mode)
        {
            case BEACON_MODE_PATTERN:
            {
                int64_t now_us = esp_timer_get_time();

                if (now_us >= ctx->deadline_us)
                {
                    ctx->mode = BEACON_MODE_OFF;
                    level_pct = 0;
                    ESP_LOGI(TAG, "Attention pattern done");
                }
                else
                {
                    level_pct = beacon_pattern_level(ctx, now_us);
                    tick_ms   = BEACON_TICK_MS;
                }
                break;
            }

            case BEACON_MODE_BLINK:
            {
                int64_t now_us = esp_timer_get_time();

                if (now_us >= ctx->deadline_us)
                {
                    ctx->mode = BEACON_MODE_OFF;
                    level_pct = 0;
                }
                else
                {
                    uint32_t elapsed_ms = (uint32_t) ((now_us - ctx->start_us) / 1000);
                    uint32_t phase_ms   = elapsed_ms % (BEACON_BLINK_ON_MS + BEACON_BLINK_OFF_MS);

                    level_pct = phase_ms < BEACON_BLINK_ON_MS ? ctx->brightness_pct : 0;
                    tick_ms   = BEACON_TICK_MS;
                }
                break;
            }

            case BEACON_MODE_STEADY:
                level_pct = ctx->steady_pct;
                break;

            default:
                level_pct = 0;
                break;
        }

        xSemaphoreGive(ctx->lock);

        if (level_pct != ctx->level_pct)
        {
            beacon_write_level(ctx, level_pct);
        }

        vTaskDelay(pdMS_TO_TICKS(tick_ms));
    }
}

/* Perceived level in percent at this moment of the running pattern. Called with the lock held. */
static uint32_t beacon_pattern_level(const beacon_ctx_t *ctx, int64_t now_us)
{
    uint32_t elapsed_ms   = (uint32_t) ((now_us - ctx->start_us) / 1000);
    uint32_t remaining_ms = (uint32_t) ((ctx->deadline_us - now_us) / 1000);
    float    level;

    if (elapsed_ms < BEACON_SNAP_END_MS)
    {
        level = 100.0f * (float) elapsed_ms / (float) BEACON_SNAP_MS;
    }
    else if (elapsed_ms < BEACON_HOLD_END_MS)
    {
        level = 100.0f;
    }
    else
    {
        level = beacon_flash_on(ctx, elapsed_ms - BEACON_HOLD_END_MS) ? 100.0f : 0.0f;
    }

    /* Whatever the pattern is doing, the last second is a fade to black */
    if (remaining_ms < BEACON_FADE_OUT_MS)
    {
        level *= (float) remaining_ms / (float) BEACON_FADE_OUT_MS;
    }

    level = level * (float) ctx->brightness_pct / 100.0f;

    return (uint32_t) (level + 0.5f);
}

/*
 * Whether the light is lit this far into the flashing, which is everything
 * after the opening snap and hold.
 *
 * The answer depends on nothing but the elapsed time and the seed the run
 * started with: there is no phase to drift and nothing to reset, so restarting
 * the pattern is still no more than moving the start time.
 */
static bool beacon_flash_on(const beacon_ctx_t *ctx, uint32_t flash_ms)
{
    uint32_t slot     = flash_ms / BEACON_SLOT_MS;
    uint32_t phase_ms = flash_ms % BEACON_SLOT_MS;
    uint32_t dice     = beacon_mix(slot + ctx->seed);

    uint32_t flashes  = BEACON_FLASH_MIN + dice % (BEACON_FLASH_MAX - BEACON_FLASH_MIN + 1);
    uint32_t on_ms    = BEACON_ON_MIN_MS + (dice >> 4) % (BEACON_ON_MAX_MS - BEACON_ON_MIN_MS + 1);
    uint32_t gap_ms   = BEACON_GAP_MIN_MS + (dice >> 12) % (BEACON_GAP_MAX_MS - BEACON_GAP_MIN_MS + 1);
    uint32_t burst_ms = flashes * on_ms + (flashes - 1) * gap_ms;
    uint32_t start_ms = (dice >> 20) % (BEACON_SLOT_MS - burst_ms + 1);

    if (phase_ms < start_ms || phase_ms >= start_ms + burst_ms)
    {
        return false;
    }

    return (phase_ms - start_ms) % (on_ms + gap_ms) < on_ms;
}

/*
 * Scatters the bits of a slot number so that consecutive slots look nothing
 * alike. Any decent integer mix would do; this one is cheap and has no state,
 * which is what keeps the pattern a function of the time alone.
 */
static uint32_t beacon_mix(uint32_t value)
{
    value ^= value >> 16;
    value *= 0x7feb352dU;
    value ^= value >> 15;
    value *= 0x846ca68bU;
    value ^= value >> 16;

    return value;
}

static void beacon_write_level(beacon_ctx_t *ctx, uint32_t level_pct)
{
    esp_err_t err;
    uint32_t  duty = (uint32_t) (powf((float) level_pct / 100.0f, BEACON_GAMMA) * (float) BEACON_PWM_MAX_DUTY + 0.5f);

    err = ledc_set_duty(ctx->pwm_mode, ctx->pwm_channel, duty);
    if (err == ESP_OK)
    {
        err = ledc_update_duty(ctx->pwm_mode, ctx->pwm_channel);
    }

    if (err != ESP_OK)
    {
        ESP_LOGE(TAG, "Failed to set duty (%s)", esp_err_to_name(err));
        return;
    }

    ctx->level_pct = level_pct;
}
