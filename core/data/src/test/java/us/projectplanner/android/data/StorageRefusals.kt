package us.projectplanner.android.data

import com.google.firebase.storage.StorageException
import java.io.IOException

/** What Firebase Storage throws when its rules refuse a file, and when the signal is lost. */
internal fun storageRefused(): Exception = StorageException.fromExceptionAndHttpCode(null, 403)!!
internal fun storageUnreachable(): Exception = StorageException.fromExceptionAndHttpCode(IOException("connection reset"), 0)!!
