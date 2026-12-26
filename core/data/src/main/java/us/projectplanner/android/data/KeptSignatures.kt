package us.projectplanner.android.data

/** A signature kept to sync ([ToolboxSignOutcome.PendingSync]): whose it is, the job, the issue and the signed row's id. */
data class KeptSignature(val organizationId: String, val uid: String, val jobId: String, val issueId: String, val signatureId: String)

/**
 * The signatures this phone has sent and the server has not confirmed, kept after the app closes (iOS
 * `PendingToolboxSignatureStore`), so "will sync" still shows and a signature the server never took is still told. Ids
 * only: the signature itself is in Firestore's own queue, which this neither reads nor changes. The app keeps it in its
 * own preferences file; a fake in tests.
 */
interface KeptSignatures {
    /** Every signature still kept. */
    fun all(): Set<KeptSignature>

    /** Saved for good when it returns: the app may be closed straight after. */
    fun add(one: KeptSignature)
    fun remove(gone: Set<KeptSignature>)

    /** Keeps nothing. */
    object None : KeptSignatures {
        override fun all() = emptySet<KeptSignature>()
        override fun add(one: KeptSignature) = Unit
        override fun remove(gone: Set<KeptSignature>) = Unit
    }
}
