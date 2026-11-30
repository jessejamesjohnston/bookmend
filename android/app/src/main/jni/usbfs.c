/*
 * The three usbfs requests Android's USB API doesn't offer, issued on the descriptor of a
 * connection the app already opened (UsbDeviceConnection.getFileDescriptor). Each returns 0, or
 * the errno the kernel gave, read straight after the call. Used only for a port reset that keeps
 * the drive with the app. Nothing here opens or closes a descriptor: the connection owns it. The
 * Kotlin side (Usbfs.kt) checks the descriptor and interface number before calling.
 */
#include <errno.h>
#include <jni.h>
#include <linux/usbdevice_fs.h>
#include <sys/ioctl.h>

static jint result(int ret) { return ret < 0 ? errno : 0; }

JNIEXPORT jint JNICALL
Java_com_merrimentlabs_bookmend_usb_Usbfs_nativeRelease(JNIEnv *env, jclass cls, jint fd, jint number) {
    unsigned int interface = (unsigned int) number;
    return result(ioctl(fd, USBDEVFS_RELEASEINTERFACE, &interface));
}

JNIEXPORT jint JNICALL
Java_com_merrimentlabs_bookmend_usb_Usbfs_nativeClaim(JNIEnv *env, jclass cls, jint fd, jint number) {
    unsigned int interface = (unsigned int) number;
    return result(ioctl(fd, USBDEVFS_CLAIMINTERFACE, &interface));
}

JNIEXPORT jint JNICALL
Java_com_merrimentlabs_bookmend_usb_Usbfs_nativeReset(JNIEnv *env, jclass cls, jint fd) {
    return result(ioctl(fd, USBDEVFS_RESET, 0));
}
