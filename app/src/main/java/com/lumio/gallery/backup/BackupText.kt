package com.lumio.gallery.backup

import android.content.Context
import com.lumio.gallery.R

internal fun backupText(context: Context, value: String): String {
    val separator = value.indexOf(": ")
    val message = if (separator < 0) value else value.substring(separator + 2)
    val resource = when (message) {
        "Transfer" -> R.string.backup_transfer
        "No selected files remain safely verified." -> R.string.backup_delete_unsafe
        "Select at most 2,000 files per deletion request." -> R.string.backup_delete_limit
        "USB disconnected" -> R.string.backup_usb_disconnected
        "Preparing" -> R.string.backup_status_preparing
        "Completed" -> R.string.backup_status_completed
        "Running" -> R.string.backup_status_running
        "Cancelled" -> R.string.backup_status_cancelled
        "Interrupted" -> R.string.backup_status_interrupted
        "Completed with errors" -> R.string.backup_status_errors
        "Backing up" -> R.string.backup_status_backing_up
        "Verifying backup" -> R.string.backup_status_verifying
        "Restoring" -> R.string.backup_status_restoring
        "Insufficient USB space" -> R.string.backup_error_space
        "Select a USB destination" -> R.string.backup_error_destination
        "USB unavailable or permission revoked" -> R.string.backup_error_usb_permission
        "Select a removable USB storage folder" -> R.string.backup_error_usb_folder
        "Select a removable USB drive" -> R.string.backup_error_usb_drive
        "USB drive is read-only or unavailable" -> R.string.backup_error_usb_write
        "File exceeds FAT32 maximum size" -> R.string.backup_error_fat32
        "Transfer failed" -> R.string.backup_error_transfer
        else -> return value
    }
    return if (separator < 0) context.getString(resource)
    else value.substring(0, separator + 2) + context.getString(resource)
}
