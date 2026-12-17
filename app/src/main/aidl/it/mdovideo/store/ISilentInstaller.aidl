package it.mdovideo.store;

import android.os.ParcelFileDescriptor;

interface ISilentInstaller {
    String install(in ParcelFileDescriptor apk, long size) = 0;
    void destroy() = 16777114;
}
