package com.izzyan.sgdeliveryplanner

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],manifest=Config.NONE)
class OfflineMapMetadataLimitTest {
    private fun extractMetadata(size:Int):IOException {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val folder=File(context.cacheDir,"map-metadata-${UUID.randomUUID()}").apply {mkdirs()}
        try {
            val archive=File(folder,"pack.zip")
            ZipOutputStream(archive.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("metadata.json"))
                zip.write("{}".toByteArray())
                zip.write(ByteArray(size-2) {' '.code.toByte()})
                zip.closeEntry()
            }
            val method=OfflineMapPackageManager::class.java.getDeclaredMethod("extractPack",
                File::class.java,File::class.java,File::class.java,
                Long::class.javaPrimitiveType,String::class.java,Long::class.javaPrimitiveType,String::class.java)
                .apply {isAccessible=true}
            val error=assertThrows(InvocationTargetException::class.java) {
                method.invoke(OfflineMapPackageManager(context),archive,File(folder,"graph"),File(folder,"tiles"),
                    0L,"",0L,"")
            }.cause
            assertTrue(error is IOException)
            return error as IOException
        } finally {folder.deleteRecursively()}
    }
    @Test fun highlyCompressedMetadataIsRejectedBeforeDrainingTheWholeEntry() {
        val error=extractMetadata(1_000_000)
        assertEquals("Offline ZIP metadata exceeds 40000 bytes",error.message)
    }
    @Test fun ordinaryMetadataStillReachesTheRequiredGraphValidation() {
        val error=extractMetadata(40000)
        assertEquals("Offline package is missing road graph or rendered road map",error.message)
    }
}
