package com.self.zai.phone

import android.os.Build

/** Vendor-specific input and jump-dialog automation are opt-in features. */
object OemSupport {
    fun matches(brand: String?, maker: String?): Boolean =
        listOfNotNull(brand, maker).any { it.equals("vivo", true) || it.equals("iqoo", true) }
    @JvmStatic fun isVivoFamily(): Boolean = matches(Build.BRAND, Build.MANUFACTURER)
}
