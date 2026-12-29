/*
 * Copyright 2021 Jeremy Jamet / Kunzisoft.
 *     
 * This file is part of KeePassDX.
 *
 *  KeePassDX is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  KeePassDX is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with KeePassDX.  If not, see <http://www.gnu.org/licenses/>.
 *
 */
package com.kunzisoft.keepass.database.action

import android.content.Context
import it.ortix.password.backup
import it.ortix.password.compareConflict
import it.ortix.password.digest
import it.ortix.password.fingerprint
import java.io.File
import android.net.Uri
import com.kunzisoft.keepass.database.ContextualDatabase
import com.kunzisoft.keepass.database.MainCredential
import com.kunzisoft.keepass.database.element.MasterCredential
import com.kunzisoft.keepass.database.exception.UnknownDatabaseLocationException
import com.kunzisoft.keepass.hardware.HardwareKey
import com.kunzisoft.keepass.tasks.ProgressTaskUpdater
import com.kunzisoft.keepass.utils.AppUtil.getLimits
import com.kunzisoft.keepass.utils.getUriInputStream

class MergeDatabaseRunnable(
    context: Context,
    private val mDatabaseToMergeUri: Uri?,
    private val mDatabaseToMergeMainCredential: MainCredential?,
    private val mDatabaseToMergeChallengeResponseRetriever: (HardwareKey, ByteArray?) -> ByteArray,
    database: ContextualDatabase,
    save: Boolean,
    challengeResponseRetriever: (HardwareKey, ByteArray?) -> ByteArray,
    progressTaskUpdater: ProgressTaskUpdater?
) : SaveDatabaseRunnable(
    context,
    database,
    save,
    mainCredential = null,
    challengeResponseRetriever,
    progressTaskUpdater = progressTaskUpdater
) {

    private var mergeMasterCredential: MasterCredential? = null

    override fun onActionRun() {
        var snapshot: File? = null
        val confirmed = database.confirmedConflict
        database.confirmedConflict = null
        try {
            val contentResolver = context.contentResolver
            val primary = checkNotNull(database.fileUri)
            val source = mDatabaseToMergeUri ?: primary
            val expected = if (source == primary) {
                val review = context.compareConflict(database, primary)
                if (!review.safe) {
                    setError("Modifiche simultanee. Salva una copia con un altro nome e controlla i due archivi.")
                    return
                }
                review.hash
            } else checkNotNull(database.openedDigest)
            val saved = context.backup(primary, expected, true)
            val input = if (source == primary) saved else {
                val temp = File.createTempFile("merge", ".tmp", context.cacheDir)
                snapshot = temp
                val stream = contentResolver.getUriInputStream(source)
                    ?: throw UnknownDatabaseLocationException()
                stream.use { input -> temp.outputStream().use { input.copyTo(it) } }
                val fingerprint = temp.inputStream().fingerprint()
                if (mDatabaseToMergeMainCredential == null) {
                    check(confirmed != null && confirmed.first == source &&
                        confirmed.second.contentEquals(fingerprint))
                }
                check(fingerprint.contentEquals(context.digest(source)))
                temp
            }
            check(expected.contentEquals(context.digest(primary)))
            mergeMasterCredential = mDatabaseToMergeMainCredential?.toMasterCredential(contentResolver)
            database.apply {
                mergeData(
                    databaseToMergeStream = input.inputStream(),
                    databaseToMergeMasterCredential = mergeMasterCredential,
                    databaseToMergeChallengeResponseRetriever = mDatabaseToMergeChallengeResponseRetriever,
                    limits = context.getLimits(),
                    progressTaskUpdater = progressTaskUpdater
                )
                openedDigest = expected
                indicateNotSavedData()
                wasReloaded = true
            }
        } catch (e: Exception) {
            setError(e)
        } finally {
            snapshot?.delete()
        }
        // Save the database
        super.onActionRun()
        if (result.isSuccess && !database.dataModifiedSinceLastLoading &&
            confirmed != null && confirmed.first == mDatabaseToMergeUri) {
            database.mergedConflict = confirmed
        }
    }

    override fun onFinishRun() {
        mergeMasterCredential?.clear()
        super.onFinishRun()
    }
}
