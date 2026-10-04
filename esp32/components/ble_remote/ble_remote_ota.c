#include "ble_remote_ota.h"

#include <stdlib.h>
#include <string.h>

#include "esp_app_desc.h"
#include "esp_app_format.h"
#include "esp_log.h"
#include "esp_ota_ops.h"
#include "esp_system.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "freertos/semphr.h"
#include "freertos/stream_buffer.h"
#include "freertos/task.h"
#include "mbedtls/sha256.h"
#include "sdkconfig.h"

/*
 * The protocol
 * ============
 *
 * Two characteristics. The phone writes the image to the data characteristic
 * as write commands, each one a little-endian uint32 offset followed by up to
 * BLE_OTA_MAX_PAYLOAD bytes of image. Write commands carry no response, which
 * is what lets several packets go out in every connection event; waiting for a
 * response per packet would cap the transfer at one packet per event and make
 * it several times slower.
 *
 * Without responses the phone needs some other way to know it is not
 * outrunning the flash, so the control characteristic notifies the number of
 * bytes written to flash every BLE_OTA_ACK_STEP bytes, and the phone keeps no
 * more than the advertised window ahead of that. The window is smaller than
 * the buffer the packets land in, so a packet always has room however long a
 * sector erase stalls the writer. Flash writes and radio traffic overlap, which
 * is where this beats waiting for an acknowledgement per sector.
 *
 * The offsets make the stream self-checking. A packet that is not the next one
 * expected is dropped and, once, a resync notification tells the phone where
 * to carry on from; a duplicate is dropped silently. Nothing that arrives out
 * of place is ever written.
 *
 * The control characteristic is written with three commands and read for the
 * running firmware's version:
 *
 *   write  0x01 begin   uint32 size, then the image's SHA-256 (37 bytes)
 *          0x02 commit  after the phone has seen every byte acknowledged
 *          0x03 abort
 *
 *   read   protocol version, state, last error, flags (0x01 the running image
 *          is on trial), uint32 window, uint32 largest image, then the running
 *          version string
 *
 *   notify event (0 status, 1 progress, 2 resync), state, error,
 *          uint32 bytes written to flash, uint32 next offset expected
 *
 * Begin holds the drum still for the length of the update: an erase stalls
 * everything running from flash for tens of milliseconds, which is enough for
 * the Hall polling to sail past a magnet. A feeding time that falls during an
 * update waits for it to finish, and is lost only when the update succeeds and
 * the board restarts.
 *
 * Commit checks the hash, lets esp_ota_end() validate the image, switches the
 * boot partition and restarts. The bootloader runs the new image on trial; the
 * first encrypted connection from a bonded phone confirms it, and a reset
 * before then rolls back to the image that did the update.
 */

#define BLE_OTA_PROTOCOL_VERSION 1

#define BLE_OTA_BUFFER_BYTES (32 * 1024)
#define BLE_OTA_WINDOW_BYTES (24 * 1024)
#define BLE_OTA_ACK_STEP     (4 * 1024)
#define BLE_OTA_CHUNK_BYTES  4096

/*
 * An ATT MTU of 517 leaves room for 514 bytes in a write command, but no
 * attribute value may be longer than 512, and Android enforces that on every
 * write. Four of those 512 are the offset.
 */
#define BLE_OTA_OFFSET_BYTES 4
#define BLE_OTA_MAX_PAYLOAD  508

/* Enough of the image to read its header and app description before trusting any of it */
#define BLE_OTA_HEADER_BYTES (sizeof(esp_image_header_t) + sizeof(esp_image_segment_header_t) + sizeof(esp_app_desc_t))

#define BLE_OTA_IDLE_TIMEOUT_MS 15000
#define BLE_OTA_HOLD_TIMEOUT_MS 10000
#define BLE_OTA_POLL_MS         50
#define BLE_OTA_REPEAT_MS       500

/* Long enough for the final notification to leave before the radio goes down with the restart */
#define BLE_OTA_REBOOT_DELAY_MS 1500

#define BLE_OTA_STACK_SIZE  6144
#define BLE_OTA_PRIORITY    5
#define BLE_OTA_QUEUE_DEPTH 4

#define BLE_OTA_CMD_BEGIN  0x01
#define BLE_OTA_CMD_COMMIT 0x02
#define BLE_OTA_CMD_ABORT  0x03

#define BLE_OTA_FLAG_ON_TRIAL 0x01

typedef enum
{
    BLE_OTA_STATE_IDLE      = 0,
    BLE_OTA_STATE_PREPARING = 1,
    BLE_OTA_STATE_RECEIVING = 2,
    BLE_OTA_STATE_VERIFYING = 3,
    BLE_OTA_STATE_DONE      = 4, /* switched over, restarting */
    BLE_OTA_STATE_FAILED    = 5,
} ble_ota_state_t;

typedef enum
{
    BLE_OTA_ERR_NONE          = 0,
    BLE_OTA_ERR_BUSY          = 1, /* the drum would not stand still */
    BLE_OTA_ERR_TOO_LARGE     = 2,
    BLE_OTA_ERR_FLASH         = 3,
    BLE_OTA_ERR_WRONG_IMAGE   = 4, /* not a treat dispenser image for this chip */
    BLE_OTA_ERR_HASH          = 5,
    BLE_OTA_ERR_INVALID_IMAGE = 6, /* esp_ota_end() would not have it */
    BLE_OTA_ERR_INCOMPLETE    = 7,
    BLE_OTA_ERR_TIMEOUT       = 8,
    BLE_OTA_ERR_ABORTED       = 9,
    BLE_OTA_ERR_PROTOCOL      = 10,
} ble_ota_error_t;

typedef enum
{
    BLE_OTA_EVENT_STATUS   = 0,
    BLE_OTA_EVENT_PROGRESS = 1,
    BLE_OTA_EVENT_RESYNC   = 2,
} ble_ota_event_t;

typedef enum
{
    BLE_OTA_REQ_BEGIN = 0,
    BLE_OTA_REQ_COMMIT,
    BLE_OTA_REQ_ABORT,
    BLE_OTA_REQ_LINK_LOST,
    BLE_OTA_REQ_LINK_VERIFIED,
} ble_ota_req_type_t;

typedef struct
{
    ble_ota_req_type_t type;
    uint32_t           size;
    uint8_t            sha256[32];
} ble_ota_req_t;

typedef struct __attribute__((packed))
{
    uint8_t  event;
    uint8_t  state;
    uint8_t  error;
    uint32_t written;
    uint32_t expected;
} ble_ota_notify_t;

typedef struct __attribute__((packed))
{
    uint8_t  protocol;
    uint8_t  state;
    uint8_t  error;
    uint8_t  flags;
    uint32_t window;
    uint32_t max_size;
} ble_ota_info_t;

typedef struct
{
    dispenser_handle_t   drum;
    QueueHandle_t        requests;
    StreamBufferHandle_t data;
    SemaphoreHandle_t    lock;
    TaskHandle_t         task;

    /* Shared between the host task and the worker, under lock */
    uint8_t  state;
    uint8_t  error;
    bool     rx_open;
    bool     resync_sent;
    uint32_t total;
    uint32_t expected;
    uint32_t written;
    uint16_t conn_handle;
    bool     notify_enabled;

    /* The worker's own */
    esp_ota_handle_t       ota;
    bool                   ota_open;
    bool                   holding;
    mbedtls_sha256_context sha;
    uint8_t                want_sha[32];
    uint8_t                header[BLE_OTA_HEADER_BYTES];
    size_t                 header_len;
    int64_t                last_data_us;
    int64_t                last_progress_us;
    bool                   confirmed;
    uint8_t               *chunk;
} ble_ota_ctx_t;

uint16_t ble_remote_ota_control_val_handle;

static const char *TAG = "ble_ota";

static ble_ota_ctx_t s_ota = {
    .conn_handle = BLE_HS_CONN_HANDLE_NONE,
};

/* Packets arrive in the host task one at a time, so one flat buffer serves them all */
static uint8_t s_packet[BLE_OTA_OFFSET_BYTES + BLE_OTA_MAX_PAYLOAD];

static void ble_ota_task(void *arg);
static void ble_ota_begin(const ble_ota_req_t *req);
static void ble_ota_commit(void);
static void ble_ota_fail(ble_ota_error_t error);
static void ble_ota_end_session(void);
static void ble_ota_consume(const uint8_t *data, size_t length);
static bool ble_ota_check_header(void);
static void ble_ota_confirm_image(void);
static void ble_ota_drain(void);
static void ble_ota_set_state(ble_ota_state_t state, ble_ota_error_t error);
static void ble_ota_notify(ble_ota_event_t event);
static bool ble_ota_post(const ble_ota_req_t *req);
static bool ble_ota_running_on_trial(void);

esp_err_t ble_remote_ota_init(dispenser_handle_t drum)
{
    s_ota.drum     = drum;
    s_ota.requests = xQueueCreate(BLE_OTA_QUEUE_DEPTH, sizeof(ble_ota_req_t));
    s_ota.data     = xStreamBufferCreate(BLE_OTA_BUFFER_BYTES, 1);
    s_ota.lock     = xSemaphoreCreateMutex();
    s_ota.chunk    = malloc(BLE_OTA_CHUNK_BYTES);

    if (!s_ota.requests || !s_ota.data || !s_ota.lock || !s_ota.chunk)
    {
        return ESP_ERR_NO_MEM;
    }

    if (xTaskCreate(ble_ota_task, "ble_ota", BLE_OTA_STACK_SIZE, NULL, BLE_OTA_PRIORITY, &s_ota.task) != pdPASS)
    {
        return ESP_ERR_NO_MEM;
    }

    if (ble_ota_running_on_trial())
    {
        ESP_LOGW(TAG, "This image is on trial; the first phone to connect confirms it, a reset before that rolls back");
    }

    return ESP_OK;
}

void ble_remote_ota_set_link(uint16_t conn_handle)
{
    xSemaphoreTake(s_ota.lock, portMAX_DELAY);
    s_ota.conn_handle    = conn_handle;
    s_ota.notify_enabled = false;
    xSemaphoreGive(s_ota.lock);

    if (conn_handle == BLE_HS_CONN_HANDLE_NONE)
    {
        ble_ota_req_t req = {.type = BLE_OTA_REQ_LINK_LOST};

        ble_ota_post(&req);
    }
}

void ble_remote_ota_set_notify(bool enabled)
{
    xSemaphoreTake(s_ota.lock, portMAX_DELAY);
    s_ota.notify_enabled = enabled;
    xSemaphoreGive(s_ota.lock);
}

void ble_remote_ota_link_verified(void)
{
    ble_ota_req_t req = {.type = BLE_OTA_REQ_LINK_VERIFIED};

    ble_ota_post(&req);
}

int ble_remote_ota_control_access(uint16_t conn_handle, uint16_t attr_handle, struct ble_gatt_access_ctxt *ctxt,
                                  void *arg)
{
    if (ctxt->op == BLE_GATT_ACCESS_OP_READ_CHR)
    {
        const esp_partition_t *next    = esp_ota_get_next_update_partition(NULL);
        const char            *version = esp_app_get_description()->version;
        ble_ota_info_t         info    = {
                       .protocol = BLE_OTA_PROTOCOL_VERSION,
                       .flags    = ble_ota_running_on_trial() ? BLE_OTA_FLAG_ON_TRIAL : 0,
                       .window   = BLE_OTA_WINDOW_BYTES,
                       .max_size = next ? next->size : 0,
        };

        xSemaphoreTake(s_ota.lock, portMAX_DELAY);
        info.state = s_ota.state;
        info.error = s_ota.error;
        xSemaphoreGive(s_ota.lock);

        if (os_mbuf_append(ctxt->om, &info, sizeof(info)) != 0 ||
            os_mbuf_append(ctxt->om, version, strnlen(version, sizeof(esp_app_get_description()->version))) != 0)
        {
            return BLE_ATT_ERR_INSUFFICIENT_RES;
        }

        return 0;
    }

    if (ctxt->op != BLE_GATT_ACCESS_OP_WRITE_CHR)
    {
        return BLE_ATT_ERR_UNLIKELY;
    }

    uint8_t  command[1 + 4 + 32];
    uint16_t length = 0;

    if (OS_MBUF_PKTLEN(ctxt->om) > sizeof(command) ||
        ble_hs_mbuf_to_flat(ctxt->om, command, sizeof(command), &length) != 0 || length < 1)
    {
        return BLE_ATT_ERR_INVALID_ATTR_VALUE_LEN;
    }

    ble_ota_req_t req = {0};

    switch (command[0])
    {
        case BLE_OTA_CMD_BEGIN:
            if (length != sizeof(command))
            {
                return BLE_ATT_ERR_INVALID_ATTR_VALUE_LEN;
            }

            req.type = BLE_OTA_REQ_BEGIN;
            req.size = (uint32_t) command[1] | ((uint32_t) command[2] << 8) | ((uint32_t) command[3] << 16) |
                       ((uint32_t) command[4] << 24);
            memcpy(req.sha256, &command[5], sizeof(req.sha256));
            break;

        case BLE_OTA_CMD_COMMIT:
            req.type = BLE_OTA_REQ_COMMIT;
            break;

        case BLE_OTA_CMD_ABORT:
            req.type = BLE_OTA_REQ_ABORT;
            break;

        default:
            return BLE_ATT_ERR_REQ_NOT_SUPPORTED;
    }

    return ble_ota_post(&req) ? 0 : BLE_ATT_ERR_INSUFFICIENT_RES;
}

/*
 * Runs in the NimBLE host task for every packet, so it only checks the offset
 * and copies the payload into the stream buffer; the flash is the worker's.
 * The send happens under the lock so that a session the worker has just shut
 * cannot have a packet slip into the buffer after it was drained.
 */
int ble_remote_ota_data_access(uint16_t conn_handle, uint16_t attr_handle, struct ble_gatt_access_ctxt *ctxt, void *arg)
{
    uint16_t length = 0;
    bool     resync = false;

    if (ctxt->op != BLE_GATT_ACCESS_OP_WRITE_CHR)
    {
        return BLE_ATT_ERR_UNLIKELY;
    }

    if (OS_MBUF_PKTLEN(ctxt->om) <= BLE_OTA_OFFSET_BYTES || OS_MBUF_PKTLEN(ctxt->om) > sizeof(s_packet) ||
        ble_hs_mbuf_to_flat(ctxt->om, s_packet, sizeof(s_packet), &length) != 0)
    {
        return BLE_ATT_ERR_INVALID_ATTR_VALUE_LEN;
    }

    uint32_t offset = (uint32_t) s_packet[0] | ((uint32_t) s_packet[1] << 8) | ((uint32_t) s_packet[2] << 16) |
                      ((uint32_t) s_packet[3] << 24);
    size_t payload = length - BLE_OTA_OFFSET_BYTES;

    xSemaphoreTake(s_ota.lock, portMAX_DELAY);

    if (s_ota.rx_open && offset >= s_ota.expected)
    {
        bool in_place = offset == s_ota.expected && offset + payload <= s_ota.total &&
                        xStreamBufferSpacesAvailable(s_ota.data) >= payload;

        if (in_place)
        {
            xStreamBufferSend(s_ota.data, &s_packet[BLE_OTA_OFFSET_BYTES], payload, 0);
            s_ota.expected += payload;
            s_ota.resync_sent = false;
        }
        else if (!s_ota.resync_sent)
        {
            /* Once per gap: everything still in flight behind the lost packet is dropped quietly */
            s_ota.resync_sent = true;
            resync            = true;
        }
    }

    xSemaphoreGive(s_ota.lock);

    if (resync)
    {
        ESP_LOGW(TAG, "Packet at %lu out of place, asking for a resend", (unsigned long) offset);
        ble_ota_notify(BLE_OTA_EVENT_RESYNC);
    }

    return 0;
}

static void ble_ota_task(void *arg)
{
    ble_ota_req_t req;

    for (;;)
    {
        bool receiving = s_ota.ota_open;

        if (receiving)
        {
            size_t received =
                xStreamBufferReceive(s_ota.data, s_ota.chunk, BLE_OTA_CHUNK_BYTES, pdMS_TO_TICKS(BLE_OTA_POLL_MS));
            int64_t now_us = esp_timer_get_time();

            if (received > 0)
            {
                s_ota.last_data_us = now_us;
                ble_ota_consume(s_ota.chunk, received);
            }
            else if (now_us - s_ota.last_data_us > (int64_t) BLE_OTA_IDLE_TIMEOUT_MS * 1000)
            {
                ESP_LOGE(TAG, "No data for %d s, giving up", BLE_OTA_IDLE_TIMEOUT_MS / 1000);
                ble_ota_fail(BLE_OTA_ERR_TIMEOUT);
            }
            else if (now_us - s_ota.last_progress_us > (int64_t) BLE_OTA_REPEAT_MS * 1000)
            {
                /*
                 * A phone that has filled its window sends nothing until it
                 * hears back, so a progress notification lost on the way would
                 * leave both ends waiting on each other. Repeating it while the
                 * line is quiet breaks that.
                 */
                ble_ota_notify(BLE_OTA_EVENT_PROGRESS);
                s_ota.last_progress_us = now_us;
            }
        }

        while (xQueueReceive(s_ota.requests, &req, receiving ? 0 : portMAX_DELAY) == pdTRUE)
        {
            switch (req.type)
            {
                case BLE_OTA_REQ_BEGIN:
                    ble_ota_begin(&req);
                    break;

                case BLE_OTA_REQ_COMMIT:
                    ble_ota_commit();
                    break;

                case BLE_OTA_REQ_ABORT:
                    if (s_ota.ota_open)
                    {
                        ESP_LOGW(TAG, "Update aborted by the phone");
                        ble_ota_fail(BLE_OTA_ERR_ABORTED);
                    }
                    else
                    {
                        ble_ota_set_state(BLE_OTA_STATE_IDLE, BLE_OTA_ERR_NONE);
                        ble_ota_notify(BLE_OTA_EVENT_STATUS);
                    }
                    break;

                case BLE_OTA_REQ_LINK_LOST:
                    if (s_ota.ota_open)
                    {
                        ESP_LOGW(TAG, "Phone went away mid-update");
                        ble_ota_fail(BLE_OTA_ERR_ABORTED);
                    }

                    /* Nobody is left to read a failure, and the next phone starts from a clean slate */
                    ble_ota_set_state(BLE_OTA_STATE_IDLE, BLE_OTA_ERR_NONE);
                    break;

                case BLE_OTA_REQ_LINK_VERIFIED:
                    ble_ota_confirm_image();
                    break;
            }

            /* A change of state changes how this loop waits, so go round again */
            if (receiving != s_ota.ota_open)
            {
                break;
            }
        }
    }
}

/*
 * A begin while an update is already running means the phone has started over,
 * having lost track of the first one, so the old session is abandoned rather
 * than the new one refused.
 */
static void ble_ota_begin(const ble_ota_req_t *req)
{
    esp_err_t err;

    if (s_ota.ota_open)
    {
        ESP_LOGW(TAG, "Starting over, abandoning the update in progress");
        ble_ota_end_session();
    }

    ble_ota_set_state(BLE_OTA_STATE_PREPARING, BLE_OTA_ERR_NONE);
    ble_ota_notify(BLE_OTA_EVENT_STATUS);

    const esp_partition_t *partition = esp_ota_get_next_update_partition(NULL);
    if (!partition)
    {
        ESP_LOGE(TAG, "No partition to update into");
        ble_ota_fail(BLE_OTA_ERR_FLASH);
        return;
    }

    if (req->size < BLE_OTA_HEADER_BYTES)
    {
        ble_ota_fail(BLE_OTA_ERR_PROTOCOL);
        return;
    }

    if (req->size > partition->size)
    {
        ESP_LOGE(TAG, "A %lu byte image does not fit in %s", (unsigned long) req->size, partition->label);
        ble_ota_fail(BLE_OTA_ERR_TOO_LARGE);
        return;
    }

    if (dispenser_hold(s_ota.drum, BLE_OTA_HOLD_TIMEOUT_MS) != ESP_OK)
    {
        ESP_LOGE(TAG, "The drum is busy, not starting an update");
        ble_ota_fail(BLE_OTA_ERR_BUSY);
        return;
    }

    s_ota.holding = true;

    /* Erasing sector by sector as the data arrives, rather than all 8 MB up front */
    err = esp_ota_begin(partition, OTA_WITH_SEQUENTIAL_WRITES, &s_ota.ota);
    if (err != ESP_OK)
    {
        ESP_LOGE(TAG, "Failed to start writing %s (%s)", partition->label, esp_err_to_name(err));
        ble_ota_fail(BLE_OTA_ERR_FLASH);
        return;
    }

    s_ota.ota_open   = true;
    s_ota.header_len = 0;
    memcpy(s_ota.want_sha, req->sha256, sizeof(s_ota.want_sha));

    mbedtls_sha256_init(&s_ota.sha);
    mbedtls_sha256_starts(&s_ota.sha, 0);

    ble_ota_drain();

    xSemaphoreTake(s_ota.lock, portMAX_DELAY);
    s_ota.total       = req->size;
    s_ota.expected    = 0;
    s_ota.written     = 0;
    s_ota.resync_sent = false;
    s_ota.rx_open     = true;
    s_ota.state       = BLE_OTA_STATE_RECEIVING;
    s_ota.error       = BLE_OTA_ERR_NONE;
    xSemaphoreGive(s_ota.lock);

    s_ota.last_data_us     = esp_timer_get_time();
    s_ota.last_progress_us = s_ota.last_data_us;

    ESP_LOGI(TAG, "Receiving %lu bytes into %s", (unsigned long) req->size, partition->label);
    ble_ota_notify(BLE_OTA_EVENT_STATUS);
}

static void ble_ota_consume(const uint8_t *data, size_t length)
{
    /* Nothing is written until the header has shown this is an image for this board */
    if (s_ota.header_len < BLE_OTA_HEADER_BYTES)
    {
        size_t take = BLE_OTA_HEADER_BYTES - s_ota.header_len;

        if (take > length)
        {
            take = length;
        }

        memcpy(&s_ota.header[s_ota.header_len], data, take);
        s_ota.header_len += take;

        if (s_ota.header_len == BLE_OTA_HEADER_BYTES && !ble_ota_check_header())
        {
            ble_ota_fail(BLE_OTA_ERR_WRONG_IMAGE);
            return;
        }
    }

    esp_err_t err = esp_ota_write(s_ota.ota, data, length);
    if (err != ESP_OK)
    {
        ESP_LOGE(TAG, "Flash write failed (%s)", esp_err_to_name(err));
        ble_ota_fail(err == ESP_ERR_OTA_VALIDATE_FAILED ? BLE_OTA_ERR_WRONG_IMAGE : BLE_OTA_ERR_FLASH);
        return;
    }

    mbedtls_sha256_update(&s_ota.sha, data, length);

    xSemaphoreTake(s_ota.lock, portMAX_DELAY);
    uint32_t before = s_ota.written;
    s_ota.written += length;
    uint32_t after = s_ota.written;
    uint32_t total = s_ota.total;
    xSemaphoreGive(s_ota.lock);

    if (after / BLE_OTA_ACK_STEP != before / BLE_OTA_ACK_STEP || after == total)
    {
        ble_ota_notify(BLE_OTA_EVENT_PROGRESS);
        s_ota.last_progress_us = esp_timer_get_time();
    }
}

/*
 * The phone checks the same things before it sends anything, but a phone is not
 * to be trusted with keeping a dog fed: the project name and chip are checked
 * here too, so an image for another board never gets as far as the boot
 * partition.
 */
static bool ble_ota_check_header(void)
{
    const esp_image_header_t *image = (const esp_image_header_t *) s_ota.header;
    const esp_app_desc_t     *desc =
        (const esp_app_desc_t *) &s_ota.header[sizeof(esp_image_header_t) + sizeof(esp_image_segment_header_t)];
    const esp_app_desc_t *running = esp_app_get_description();

    if (image->magic != ESP_IMAGE_HEADER_MAGIC || image->chip_id != CONFIG_IDF_FIRMWARE_CHIP_ID)
    {
        ESP_LOGE(TAG, "Not an image for this chip");
        return false;
    }

    if (desc->magic_word != ESP_APP_DESC_MAGIC_WORD ||
        strncmp(desc->project_name, running->project_name, sizeof(desc->project_name)) != 0)
    {
        ESP_LOGE(TAG, "Not a %s image", running->project_name);
        return false;
    }

    ESP_LOGI(TAG, "Image is %s %.*s, running %s", desc->project_name, (int) sizeof(desc->version), desc->version,
             running->version);
    return true;
}

static void ble_ota_commit(void)
{
    uint8_t   sha[32];
    esp_err_t err;

    if (!s_ota.ota_open)
    {
        ble_ota_set_state(BLE_OTA_STATE_FAILED, BLE_OTA_ERR_PROTOCOL);
        ble_ota_notify(BLE_OTA_EVENT_STATUS);
        return;
    }

    /* Whatever is still in the buffer was acknowledged as received, so it goes in before anything is judged */
    for (;;)
    {
        size_t received = xStreamBufferReceive(s_ota.data, s_ota.chunk, BLE_OTA_CHUNK_BYTES, 0);
        if (received == 0 || !s_ota.ota_open)
        {
            break;
        }

        ble_ota_consume(s_ota.chunk, received);
    }

    if (!s_ota.ota_open)
    {
        return;
    }

    xSemaphoreTake(s_ota.lock, portMAX_DELAY);
    bool complete = s_ota.written == s_ota.total;
    s_ota.rx_open = false;
    xSemaphoreGive(s_ota.lock);

    if (!complete)
    {
        ble_ota_fail(BLE_OTA_ERR_INCOMPLETE);
        return;
    }

    ble_ota_set_state(BLE_OTA_STATE_VERIFYING, BLE_OTA_ERR_NONE);
    ble_ota_notify(BLE_OTA_EVENT_STATUS);

    mbedtls_sha256_finish(&s_ota.sha, sha);
    mbedtls_sha256_free(&s_ota.sha);

    if (memcmp(sha, s_ota.want_sha, sizeof(sha)) != 0)
    {
        ESP_LOGE(TAG, "Image hash does not match what the phone sent");
        ble_ota_fail(BLE_OTA_ERR_HASH);
        return;
    }

    /* esp_ota_end() releases the handle whatever it decides, so the session is shut from here on */
    err            = esp_ota_end(s_ota.ota);
    s_ota.ota_open = false;
    if (err != ESP_OK)
    {
        ESP_LOGE(TAG, "Image did not validate (%s)", esp_err_to_name(err));
        ble_ota_fail(err == ESP_ERR_OTA_VALIDATE_FAILED ? BLE_OTA_ERR_INVALID_IMAGE : BLE_OTA_ERR_FLASH);
        return;
    }

    const esp_partition_t *partition = esp_ota_get_next_update_partition(NULL);

    err = esp_ota_set_boot_partition(partition);
    if (err != ESP_OK)
    {
        ESP_LOGE(TAG, "Could not switch the boot partition (%s)", esp_err_to_name(err));
        ble_ota_fail(BLE_OTA_ERR_FLASH);
        return;
    }

    ESP_LOGW(TAG, "Update written to %s, restarting into it", partition->label);

    ble_ota_set_state(BLE_OTA_STATE_DONE, BLE_OTA_ERR_NONE);
    ble_ota_notify(BLE_OTA_EVENT_STATUS);

    /* The drum stays held: nothing should start turning in the second before the restart */
    vTaskDelay(pdMS_TO_TICKS(BLE_OTA_REBOOT_DELAY_MS));
    esp_restart();
}

static void ble_ota_fail(ble_ota_error_t error)
{
    ESP_LOGE(TAG, "Update failed (error %d)", (int) error);

    ble_ota_end_session();
    ble_ota_set_state(BLE_OTA_STATE_FAILED, error);
    ble_ota_notify(BLE_OTA_EVENT_STATUS);
}

/* Shut whatever is open: the receive window, the half-written partition, the hold on the drum */
static void ble_ota_end_session(void)
{
    xSemaphoreTake(s_ota.lock, portMAX_DELAY);
    s_ota.rx_open = false;
    xSemaphoreGive(s_ota.lock);

    if (s_ota.ota_open)
    {
        esp_ota_abort(s_ota.ota);
        mbedtls_sha256_free(&s_ota.sha);
        s_ota.ota_open = false;
    }

    ble_ota_drain();

    if (s_ota.holding)
    {
        dispenser_release(s_ota.drum);
        s_ota.holding = false;
    }
}

static void ble_ota_drain(void)
{
    while (xStreamBufferReceive(s_ota.data, s_ota.chunk, BLE_OTA_CHUNK_BYTES, 0) > 0)
    {
    }
}

/*
 * A phone has connected and encrypted the link, which takes the radio, the
 * bond store and the host stack all working, so a new image that gets this far
 * can be updated again and is worth keeping.
 */
static void ble_ota_confirm_image(void)
{
    if (s_ota.confirmed || !ble_ota_running_on_trial())
    {
        s_ota.confirmed = true;
        return;
    }

    esp_err_t err = esp_ota_mark_app_valid_cancel_rollback();
    if (err != ESP_OK)
    {
        ESP_LOGE(TAG, "Could not confirm the new image (%s)", esp_err_to_name(err));
        return;
    }

    s_ota.confirmed = true;
    ESP_LOGW(TAG, "New image confirmed by a phone, rollback cancelled");
}

static bool ble_ota_running_on_trial(void)
{
    esp_ota_img_states_t state;

    return esp_ota_get_state_partition(esp_ota_get_running_partition(), &state) == ESP_OK &&
           state == ESP_OTA_IMG_PENDING_VERIFY;
}

static void ble_ota_set_state(ble_ota_state_t state, ble_ota_error_t error)
{
    xSemaphoreTake(s_ota.lock, portMAX_DELAY);
    s_ota.state = state;
    s_ota.error = error;
    xSemaphoreGive(s_ota.lock);
}

static void ble_ota_notify(ble_ota_event_t event)
{
    ble_ota_notify_t payload;
    uint16_t         conn_handle;

    xSemaphoreTake(s_ota.lock, portMAX_DELAY);
    conn_handle      = s_ota.notify_enabled ? s_ota.conn_handle : BLE_HS_CONN_HANDLE_NONE;
    payload.event    = event;
    payload.state    = s_ota.state;
    payload.error    = s_ota.error;
    payload.written  = s_ota.written;
    payload.expected = s_ota.expected;
    xSemaphoreGive(s_ota.lock);

    if (conn_handle == BLE_HS_CONN_HANDLE_NONE)
    {
        return;
    }

    struct os_mbuf *om = ble_hs_mbuf_from_flat(&payload, sizeof(payload));
    if (!om)
    {
        ESP_LOGW(TAG, "Out of mbufs, skipping an update notification");
        return;
    }

    int rc = ble_gatts_notify_custom(conn_handle, ble_remote_ota_control_val_handle, om);
    if (rc != 0)
    {
        ESP_LOGW(TAG, "Failed to notify (rc=%d)", rc);
    }
}

static bool ble_ota_post(const ble_ota_req_t *req)
{
    if (!s_ota.requests || xQueueSend(s_ota.requests, req, 0) != pdTRUE)
    {
        ESP_LOGW(TAG, "Update request queue full");
        return false;
    }

    return true;
}
