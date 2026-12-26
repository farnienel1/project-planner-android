package us.projectplanner.android.data

import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.tasks.await

/** Who is signed in on this phone as an email of the app is about to go, and their ID token. A fake in tests. */
internal class PhoneSignIn(val uid: String, val idToken: suspend () -> String?) {
    companion object {
        fun of(auth: FirebaseAuth): () -> PhoneSignIn? = {
            auth.currentUser?.let { user -> PhoneSignIn(user.uid) { user.getIdToken(false).await().token } }
        }
    }
}
