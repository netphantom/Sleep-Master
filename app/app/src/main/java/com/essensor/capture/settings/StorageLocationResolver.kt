package com.essensor.capture.settings

import java.io.File

/**
 * [externalDirs] is what Context.getExternalFilesDirs(null) returns: index 0
 * is always the primary volume (emulated shared storage, not removable), and
 * later indexes are truly removable volumes (e.g. a real SD card) when the
 * device has one mounted. Offering "external" as a choice only makes sense
 * when a non-null index 1 exists -- otherwise it would be the same physical
 * internal storage under another name.
 */
fun isExternalStorageAvailable(externalDirs: List<File?>): Boolean =
    externalDirs.size > 1 && externalDirs[1] != null

/**
 * Falls back to internal storage, automatically and silently, when the
 * preferred location is not available (e.g. an SD card chosen in the past and
 * then physically removed).
 */
fun resolveDatabaseDir(preferred: StorageLocation, internalDir: File, externalDirs: List<File?>): File =
    if (preferred == StorageLocation.EXTERNAL && isExternalStorageAvailable(externalDirs)) {
        externalDirs[1]!!
    } else {
        internalDir
    }
