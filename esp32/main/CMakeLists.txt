idf_component_register(SRCS "console.c" "main.c"
                       REQUIRES beacon ble_remote ch224a dispenser drv5055 drv8871 gc9a01a max98357a rv3028 scheduler screen settings vsense console esp_driver_i2c esp_adc nvs_flash
                       PRIV_REQUIRES app_update esp_app_format
                       INCLUDE_DIRS "")
