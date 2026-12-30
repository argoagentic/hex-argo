package com.argoagentic.hex.updates

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller

/** Receives the result of the Android package installer session started by [Updates.install]. */
internal class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Updates.ACTION_INSTALL_STATUS) return
        val session = intent.getIntExtra(Updates.EXTRA_SESSION, -1)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Updates.onInstallStatus(context.applicationContext, session, status, intent)
    }
}
