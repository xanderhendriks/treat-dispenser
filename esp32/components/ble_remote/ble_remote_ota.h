#pragma once

/*
 * Firmware update over the dispenser service. Private to the ble_remote
 * component: ble_remote.c owns the GATT table and the GAP events, and hands
 * this file the two characteristics and the link changes it needs.
 */

#include <stdbool.h>
#include <stdint.h>

#include "dispenser.h"
#include "esp_err.h"
#include "host/ble_hs.h"

/* Value handle of the control characteristic, filled in when the GATT table is registered */
extern uint16_t ble_remote_ota_control_val_handle;

/**
 * Create the update worker. Nothing is written to flash until a phone starts
 * an update.
 *
 * @param drum Dispenser whose drum is held still while flash is written.
 * @return ESP_OK on success, ESP_ERR_NO_MEM when the task or buffers cannot be
 *         allocated.
 */
esp_err_t ble_remote_ota_init(dispenser_handle_t drum);

/* A phone connected, or BLE_HS_CONN_HANDLE_NONE when it went; losing it abandons an update */
void ble_remote_ota_set_link(uint16_t conn_handle);

/* The phone subscribed to, or unsubscribed from, control notifications */
void ble_remote_ota_set_notify(bool enabled);

/*
 * A bonded phone has encrypted the link. On an image that is running on trial
 * after an update this is the proof that the update path still works, so it is
 * what confirms the image and cancels the rollback.
 */
void ble_remote_ota_link_verified(void);

int ble_remote_ota_control_access(uint16_t conn_handle, uint16_t attr_handle, struct ble_gatt_access_ctxt *ctxt,
                                  void *arg);
int ble_remote_ota_data_access(uint16_t conn_handle, uint16_t attr_handle, struct ble_gatt_access_ctxt *ctxt,
                               void *arg);
