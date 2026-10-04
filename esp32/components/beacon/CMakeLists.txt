idf_component_register(SRCS "beacon.c"
                      INCLUDE_DIRS "include"
                      REQUIRES esp_driver_ledc esp_timer)
