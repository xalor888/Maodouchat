package org.matrix.rustsdk

import android.content.Context

/**
 * JNI bridge matching `Java_org_matrix_rustsdk_Android_init` in
 * `libmatrix_sdk_ffi.so`. The class name and package are part of the native
 * ABI, so they cannot be moved even though this is a Maodouchat module.
 */
object Android {
    init {
        System.loadLibrary("matrix_sdk_ffi")
    }

    @JvmStatic
    external fun init(context: Context)
}
