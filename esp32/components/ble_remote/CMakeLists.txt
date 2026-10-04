idf_component_register(SRCS "ble_remote.c" "ble_remote_ota.c"
                      INCLUDE_DIRS "include"
                      REQUIRES dispenser scheduler settings rv3028 bt esp_timer
                      PRIV_REQUIRES app_update esp_app_format mbedtls)
