LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)
LOCAL_MODULE := bookmend_usbfs
LOCAL_SRC_FILES := usbfs.c
LOCAL_CFLAGS := -Wall -Werror
LOCAL_LDFLAGS := -Wl,-z,max-page-size=16384
include $(BUILD_SHARED_LIBRARY)
