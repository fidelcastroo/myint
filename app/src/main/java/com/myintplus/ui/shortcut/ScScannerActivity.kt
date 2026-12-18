package com.myintplus.ui.shortcut

import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.myintplus.R
import com.myintplus.extension.toastError
import com.myintplus.extension.toastSuccess
import com.myintplus.handler.AdminPrivacy
import com.myintplus.handler.AngConfigManager
import com.myintplus.handler.MmkvManager
import com.myintplus.ui.mobile.base.HelperBaseComponentActivity
import com.myintplus.ui.mobile.main.MainActivity

class ScScannerActivity : HelperBaseComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
    }

    @Composable
    override fun ScreenContent() {
        LaunchedEffect(Unit) {
            importQRcode()
        }
    }

    private fun importQRcode() {
        val email = MmkvManager.getSignedInEmail()
        if (!AdminPrivacy.isVerifiedAdmin(email, MmkvManager.isAdminVerifiedForEmail(email))) {
            toastError(R.string.toast_action_not_allowed)
            finish()
            return
        }
        launchQRCodeScanner { scanResult ->
            if (scanResult != null) {
                val (count, countSub) = AngConfigManager.importBatchConfig(scanResult, "", false)

                if (count + countSub > 0) {
                    toastSuccess(R.string.toast_success)
                } else {
                    toastError(R.string.toast_failure)
                }

                startActivity(Intent(this, MainActivity::class.java))
            }
            finish()
        }
    }
}