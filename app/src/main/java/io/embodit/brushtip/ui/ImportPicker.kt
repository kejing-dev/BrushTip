package io.embodit.brushtip.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import io.embodit.brushtip.platform.BtLog

/**
 * "导入我的字帖图" (design `content.importImage`, needsCheck N1): the system document picker, no storage permission. A
 * small helper activity asks for one JPG / PNG and hands the URI (with a persistable read grant) to the controller.
 */
object ImportPicker {
    fun launch(context: Context?) {
        val c = context ?: return
        runCatching {
            c.startActivity(Intent(c, PickActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            BtLog.w("IMPORT picker unavailable: $it")
            BtController.onImportPicked(null)
        }
    }
}

class PickActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/jpeg", "image/png"))
        runCatching {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ)
        }.onFailure {
            BtLog.w("IMPORT no document picker: $it")
            BtController.onImportPicked(null)
            finish()
        }
    }

    @Deprecated("platform callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = if (resultCode == RESULT_OK) data?.data else null
        if (uri != null) runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        BtLog.i("IMPORT picked=${uri != null}")
        BtController.onImportPicked(uri?.toString())
        finish()
    }

    private companion object {
        const val REQ = 41
    }
}
