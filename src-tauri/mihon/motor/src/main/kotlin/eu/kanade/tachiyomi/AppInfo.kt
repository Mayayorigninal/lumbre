// Adaptado de https://github.com/mihonapp/mihon
// Copyright Mihon Open Source Project, Apache License 2.0
package eu.kanade.tachiyomi

import eu.kanade.tachiyomi.source.model.SManga

/** Lo que las extensiones preguntan sobre la app que las ejecuta. */
@Suppress("UNUSED")
object AppInfo {
    fun getVersionCode(): Int = 39
    fun getVersionName(): String = "0.21.3"
    fun getSupportedImageMimeTypes(): List<String> = listOf("image/avif", "image/gif", "image/jpeg", "image/png", "image/webp")
    fun getMaxContentRating(): SManga.ContentRating = SManga.ContentRating.Adults
}
