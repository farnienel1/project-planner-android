package us.projectplanner.android.data

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.write.CreateGuard
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.authClaimsMarkerPath
import us.projectplanner.android.rulebook.effectivePermissions
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.permissionLevelOf
import us.projectplanner.android.rulebook.personIdSet
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.valueOrNull
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.UUID

/**
 * The Firebase emulator rig of the writer rules tests ([BookingWriteRulesEmulatorTest], [OwnAccountRulesEmulatorTest]):
 * web's real `firestore.rules`, read in place by the emulator (owner answer Q7, never copied), and one signed-in
 * Firebase app per person.
 *
 * Each person signs in **with an email and a password**, as the app does, so the rules see `request.auth.token.email`
 * (the Operatives row and `userEmails` rules read it; a custom-token sign-in has no email). Their custom claims are the
 * rulebook's own `authClaimsForPerson` (RULEBOOK §16), set on the Auth emulator account with its admin access
 * (`Authorization: Bearer owner`), so the claim-based rules (`callerOrg`, `callerHomeFlags`) see what production would.
 * The starting documents are put in the same way; every write under test goes through the rules.
 *
 * The phone emulator reaches the Mac as 10.0.2.2. `demo-` projects never touch a real Firebase project.
 */
internal class WriterRulesRig(private val tag: String) {
    companion object {
        const val HOST = "10.0.2.2"
        const val PROJECT = "demo-pp-rules"
        const val ZONE = "Europe/London"
        private const val PROBE_TRIES = 5
        const val SKIPPED = "SKIPPED, NOT PASSED: Firebase emulators not running on the Mac (see the class comment)"

        private fun reachable(port: Int): Boolean = runCatching {
            Socket().use { it.connect(InetSocketAddress(HOST, port), 500) }
        }.isSuccess

        /**
         * Firestore (8080) and Auth (9099) emulators answer. Without them every test is skipped, not failed, and
         * Gradle still says BUILD SUCCESSFUL: a skipped run proves nothing. So the skip is logged once, loudly, and
         * the owner checks the test report shows 0 skipped.
         *
         * Asked once per run and kept, so it looks up to [PROBE_TRIES] times, a second apart, before giving up: one
         * slow first connection just after the phone booted is the likely reason every class of this rig was skipped in
         * CI on 12 Dec.
         */
        val emulatorsUp: Boolean by lazy {
            val up = (1..PROBE_TRIES).any { attempt ->
                (reachable(8080) && reachable(9099)).also { if (!it && attempt < PROBE_TRIES) Thread.sleep(1_000) }
            }
            if (!up) Log.w("WriterRulesRig", "$SKIPPED. Every writer rules test is skipped; nothing was checked against the rules.")
            up
        }

        /** Every database a rig of this run opened and has not closed yet. */
        private val open = mutableListOf<FirebaseFirestore>()

        /**
         * Closes what the classes before this one opened. Android lets one app hold 100 network listeners and every open
         * Firestore holds some, so with a rig per class kept to the end the run crashed at the 101st
         * (`ConnectivityManager$TooManyRequestsException`, 24 Dec). Classes run one after another, so nothing uses these.
         * The [FirebaseApp] itself stays: deleting it breaks every later test (see `DataParityEmulatorTest.closeApp`).
         */
        private suspend fun closeEarlier() {
            for (db in open) withTimeoutOrNull(10_000) { db.terminate().await(); true } ?: Log.w("WriterRulesRig", "An earlier test's Firestore did not close in time")
            open.clear()
        }
    }

    class Person(
        val key: String,
        val uid: String,
        val email: String,
        val organizationId: String,
        /** The `users/{uid}` document as seeded. */
        val document: JsonObject,
        val db: FirebaseFirestore,
    )

    val run: String = UUID.randomUUID().toString().take(8)
    val org: String = "org-$tag-$run"
    val orgName: String = "Writer rules $tag"
    private val password = "pw-$run-pw"
    val people = mutableListOf<Person>()

    /** The organisation documents (GB, so `organizationTimeZone` is [ZONE]). */
    fun organisation(id: String = org, name: String = orgName) =
        seed("organizations", id, rigObj("name" to name, "country" to "GB"))

    /**
     * The organisation's security switches on, as `platformConfig/app` names them. The document is replaced whole: only
     * [org] has them, so a class that does not ask is unchanged. [also]: other switches named the same way (`ghostAccounts`).
     */
    fun securitySwitchesOn(vararg also: String) = seed("platformConfig", "app", JsonObject(
        (listOf("enforcedReads", "privatePay", "operativeOwnLeave") + also).associate { "${it}OrganizationIds" to rigJson(listOf(org)) },
    ))

    /**
     * A person of [organizationId] with [role] (`admin`, `manager`, `operative`), seeded, signed in, and given their own
     * Firebase app and Firestore (memory cache only, so every read is the server's). [extra] fields join the `users`
     * document, and so the claims (`operatives: true` for a manager with that permission; `formerUserIds`). [membershipHere]: they
     * are of [org] too, with this as `users/{uid}/orgMemberships/{org}`, and [organizationId] is their own company.
     */
    suspend fun person(
        key: String, role: String, organizationId: String = org, extra: JsonObject = JsonObject(emptyMap()), membershipHere: JsonObject? = null,
    ): Person {
        if (people.isEmpty()) closeEarlier()
        val uid = "$key-$run"
        val email = "$key-$run@example.test"
        val document = JsonObject(buildMap {
            put("firstName", JsonPrimitive(key.replaceFirstChar(Char::uppercase)))
            put("lastName", JsonPrimitive("Tester"))
            put("email", JsonPrimitive(email))
            put("role", JsonPrimitive(role))
            put("organizationId", JsonPrimitive(organizationId))
            put("isActive", JsonPrimitive(true))
            put("passwordSet", JsonPrimitive(true))
            if (role == "admin") put("adminAccess", JsonPrimitive(true))
            if (role == "manager") put("manager", JsonPrimitive(true))
            if (role == "operative") {
                put("operativeMode", JsonPrimitive(true))
                put("permissions", JsonObject(mapOf("operativeMode" to JsonPrimitive(true))))
            }
            putAll(extra)
        })
        seed("users", uid, document)
        if (membershipHere != null) seed("users/$uid/orgMemberships", org, membershipHere)
        val claims = claimsFor(uid, document, organizationId, membershipHere = membershipHere)
        authAdmin("accounts", rigObj("localId" to uid, "email" to email, "password" to password))
        authAdmin("accounts:update", rigObj("localId" to uid, "customAttributes" to claims.toString()))

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "writerRules-$tag-$key-$run"
        val app = FirebaseApp.getApps(context).firstOrNull { it.name == name } ?: FirebaseApp.initializeApp(
            context,
            FirebaseOptions.Builder().setProjectId(PROJECT).setApplicationId("1:1:android:1").setApiKey("demo-api-key").build(),
            name,
        )
        val auth = FirebaseAuth.getInstance(app).apply { useEmulator(HOST, 9099) }
        val db = FirebaseFirestore.getInstance(app).apply {
            useEmulator(HOST, 8080)
            firestoreSettings = FirebaseFirestoreSettings.Builder().setLocalCacheSettings(MemoryCacheSettings.newBuilder().build()).build()
        }
        open += db
        EmulatorSignIn.answered { auth.signInWithEmailAndPassword(email, password) }
        return Person(key, uid, email, organizationId, document, db).also { people += it }
    }

    /**
     * The rulebook's claims (`authClaimsForPerson`, §16) for a person whose home organisation is [organizationId].
     * [stamp] is `pp.s` (the marker's `v`); none gives 0. [membershipHere]: theirs of [org], which is another company.
     */
    private suspend fun claimsFor(uid: String, user: JsonObject, organizationId: String, stamp: Long? = null, membershipHere: JsonObject? = null): JsonObject {
        val here = if (membershipHere == null) emptyMap() else
            mapOf(org to JsonObject(mapOf("name" to JsonPrimitive(orgName), "members" to JsonObject(mapOf(uid to membershipHere.getValue("role"))))))
        val input = JsonObject(buildMap {
            put("uid", JsonPrimitive(uid))
            put("user", user)
            put("organizations", JsonObject(mapOf(organizationId to JsonObject(mapOf("name" to JsonPrimitive(orgName)))) + here))
            put("memberships", JsonObject(if (membershipHere == null) emptyMap() else mapOf(org to membershipHere)))
            if (stamp != null) put("stamp", JsonPrimitive(stamp))
        })
        val answer = TestEngine.engine.call("authClaimsForPerson", JsonArray(listOf(input))).valueOrNull() as JsonObject
        return answer["claims"] as JsonObject
    }

    /**
     * What the Cloud Function does after a change (RULEBOOK §16): sets [who]'s custom claims to the rulebook's
     * `authClaimsForPerson` as if their users document named [homeOrganizationId], stamped [stamp]. The token they hold
     * keeps its old claims until it is refreshed. Pair it with [setAuthClaimsMarker].
     */
    suspend fun setClaims(who: Person, homeOrganizationId: String, stamp: Long) {
        val user = JsonObject(who.document + ("organizationId" to JsonPrimitive(homeOrganizationId)))
        val claims = claimsFor(who.uid, user, homeOrganizationId, stamp)
        authAdmin("accounts:update", rigObj("localId" to who.uid, "customAttributes" to claims.toString()))
    }

    /** [who]'s sign-in address is confirmed, as it is once they opened the link in an email to it. The ID token says so once it is refreshed. */
    fun confirmEmail(who: Person) = authAdmin("accounts:update", rigObj("localId" to who.uid, "emailVerified" to true))

    /**
     * The marker the Cloud Function writes, at the rulebook's `authClaimsMarkerPath` (`users/{uid}/private/authClaims`),
     * `{ v }` (created or replaced; rules not applied).
     */
    suspend fun setAuthClaimsMarker(uid: String, v: Long) {
        val path = checkNotNull(TestEngine.engine.authClaimsMarkerPath(uid)) { "the rulebook gave no marker path" }
        val name = "projects/$PROJECT/databases/(default)/documents/$path"
        val write = JsonObject(mapOf("update" to JsonObject(mapOf("name" to JsonPrimitive(name), "fields" to fields(rigObj("v" to v))))))
        post(
            URL("http://$HOST:8080/v1/projects/$PROJECT/databases/(default)/documents:commit"),
            JsonObject(mapOf("writes" to JsonArray(listOf(write)))),
            "marker of $uid",
        )
    }

    /**
     * The app's own writer over [db]. [guard] is the app's ([CreateGuard.App]) unless a test says why not; [signedIn] is the
     * account on the phone, for the writes nobody pressed for (null: none, so those are refused).
     */
    fun writer(db: FirebaseFirestore, guard: CreateGuard = CreateGuard.App, signedIn: String? = null) =
        FirestoreWriter(TestEngine.engine, FirestoreWriteSink(db), PendingWrites(), createGuard = guard, authUid = { signedIn })

    /**
     * The app's sink, keeping the server's answer to each partial `update`: the path and the error code (null when
     * accepted). For a writer whose result hides the code (`LegalPackWriter`) or that sends in the background
     * (`NotificationReadWriter`), so the test sees the write was sent and how the rules answered it.
     */
    class RecordingSink(private val inner: WriteSink) : WriteSink by inner {
        val answers = Channel<Pair<String, String?>>(Channel.UNLIMITED)

        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) =
            inner.update(path, fields) { error ->
                answers.trySend(path to error?.let { inner.errorCode(it) ?: it.toString() })
                onComplete(error)
            }

        /** The next answer from the server, within 15 seconds. */
        suspend fun next(): Pair<String, String?> = withTimeout(15_000) { answers.receive() }
    }

    fun recordingWriter(db: FirebaseFirestore): Pair<FirestoreWriter, RecordingSink> {
        val sink = RecordingSink(FirestoreWriteSink(db))
        return FirestoreWriter(TestEngine.engine, sink, PendingWrites(), createGuard = CreateGuard.App) to sink
    }

    /** The person as the app's session holds them: `parseUserDocument` and `permissionLevelOf`, in [ZONE]. */
    suspend fun session(who: Person): Session {
        val user = TestEngine.engine.parseUserDocument(who.uid, who.document, null, ZONE)!!
        return Session(
            who.uid, who.email, who.organizationId, orgName, ZONE,
            TestEngine.engine.permissionLevelOf(user)!!, user, who.document,
        )
    }

    /** Every seeded person of [org] as `parseUsers` reads them (the roster). */
    suspend fun roster(): List<JsonObject> = TestEngine.engine.parseUsers(
        people.filter { it.organizationId == org }.map { StoredDocument(it.uid, it.document) }, null, ZONE,
    )!!

    /**
     * The read plans' `JobAccessViewer` for [who], built as `OrganizationData.buildViewer` builds it (`taskViewerRole`,
     * `effectivePermissions`, `personIdSet`; iOS `buildJobAccessViewer`).
     */
    suspend fun viewer(who: Person): JsonObject {
        val engine = TestEngine.engine
        val user = engine.parseUserDocument(who.uid, who.document, null, ZONE)!!
        val role = engine.taskViewerRole(who.document)!!
        val permissions = engine.effectivePermissions(who.document)!!
        val ids = engine.personIdSet(user, JsonArray(roster()))!!
        return JsonObject(mapOf(
            "role" to role,
            "toggles" to JsonObject(mapOf(
                "projects" to JsonPrimitive(permissions.flag("projects") == true),
                "smallWorks" to JsonPrimitive(permissions.flag("smallWorks") == true),
            )),
            "uid" to JsonPrimitive(who.uid),
            "ids" to JsonArray(ids.map(::JsonPrimitive)),
            "email" to (user.text("emailKey")?.ifEmpty { null }?.let(::JsonPrimitive) ?: JsonNull),
        ))
    }

    /** The document at [path] as the server holds it, as rulebook JSON, or null when it is missing. */
    suspend fun stored(db: FirebaseFirestore, path: String): JsonObject? =
        db.document(path).get().await().takeIf { it.exists() }?.let { FirestoreJson.document(it.data) }

    // MARK: - Emulator admin access (rules not applied)

    /**
     * Puts a starting document in with the Firestore emulator's admin access, created or replaced whole (two tests of
     * one class may seed the same document, such as my `userEmails` claim). A field whose value is `{"__seconds": n}`
     * (and `"__nanos"`) is stored as a timestamp.
     */
    fun seed(parent: String, id: String, data: JsonObject) {
        val name = "projects/$PROJECT/databases/(default)/documents/$parent/$id"
        val write = JsonObject(mapOf("update" to JsonObject(mapOf("name" to JsonPrimitive(name), "fields" to fields(data)))))
        post(
            URL("http://$HOST:8080/v1/projects/$PROJECT/databases/(default)/documents:commit"),
            JsonObject(mapOf("writes" to JsonArray(listOf(write)))),
            "seeding $parent/$id",
        )
    }

    /** Deletes a document with the emulator's admin access, as [seed] writes one. */
    fun remove(parent: String, id: String) = post(
        URL("http://$HOST:8080/v1/projects/$PROJECT/databases/(default)/documents:commit"),
        JsonObject(mapOf("writes" to JsonArray(listOf(rigObj("delete" to "projects/$PROJECT/databases/(default)/documents/$parent/$id"))))),
        "removing $parent/$id",
    )

    /** An Auth emulator admin call (`accounts`, `accounts:update`). */
    private fun authAdmin(path: String, body: JsonObject) {
        post(URL("http://$HOST:9099/identitytoolkit.googleapis.com/v1/projects/$PROJECT/$path"), body, "auth $path")
    }

    private fun post(url: URL, body: JsonObject, what: String) {
        val connection = url.openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Authorization", "Bearer owner")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = connection.responseCode
        connection.disconnect()
        check(code in 200..299) { "$what answered $code" }
    }

    private fun fields(data: JsonObject) = JsonObject(data.mapValues { value(it.value) })

    private fun value(v: JsonElement): JsonObject = when {
        v is JsonNull -> JsonObject(mapOf("nullValue" to JsonNull))
        v is JsonObject && v.containsKey("__seconds") ->
            JsonObject(mapOf("timestampValue" to JsonPrimitive(java.time.Instant.ofEpochSecond((v["__seconds"] as JsonPrimitive).longOrNull ?: 0, (v["__nanos"] as? JsonPrimitive)?.longOrNull ?: 0).toString())))
        v is JsonObject -> JsonObject(mapOf("mapValue" to JsonObject(mapOf("fields" to fields(v)))))
        v is JsonArray -> JsonObject(mapOf("arrayValue" to JsonObject(mapOf("values" to JsonArray(v.map(::value))))))
        v is JsonPrimitive && v.isString -> JsonObject(mapOf("stringValue" to v))
        v is JsonPrimitive && (v.content == "true" || v.content == "false") -> JsonObject(mapOf("booleanValue" to v))
        v is JsonPrimitive && v.longOrNull != null -> JsonObject(mapOf("integerValue" to JsonPrimitive(v.content)))
        else -> JsonObject(mapOf("doubleValue" to v))
    }
}

/** A JSON object from plain values (strings, numbers, booleans, null, lists, maps, or JSON already). */
internal fun rigObj(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (k, v) -> k to rigJson(v) })

internal fun rigJson(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is String -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is List<*> -> JsonArray(v.map(::rigJson))
    is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> k.toString() to rigJson(x) })
    else -> error("not JSON: $v")
}
