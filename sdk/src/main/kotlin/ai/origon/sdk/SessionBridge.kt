package ai.origon.sdk

import ai.origon.sdk.bridge.AudioLevelsNextBridge
import ai.origon.sdk.bridge.OrpcCallResult
import ai.origon.sdk.bridge.OrpcNextResult
import ai.origon.sdk.bridge.SessionEvent
import ai.origon.sdk.bridge.SessionLoaderResult
import ai.origon.sdk.bridge.StartSessionResponse

/**
 * Native-bridge progress sink for [SessionBridge.uploadAttachment].
 *
 * **Threading.** Fires on a Rust worker thread; the JNI bridge
 * attaches the thread to the JVM via `AttachCurrentThreadAsDaemon`
 * before invoking [onProgress]. Implementations must not touch UI
 * state directly — dispatch to the main thread (or use the
 * higher-level [OrigonClient.uploadAttachment] which exposes a
 * coroutine `Flow`).
 *
 * **ABI-locked.** The Rust JNI bridge looks up `onProgress` by name
 * with signature `(JJ)V`. Don't rename or change the parameter types.
 */
fun interface UploadProgressCallback {
    /**
     * @param uploaded bytes transferred so far.
     * @param total total bytes expected, or `-1` when unknown.
     */
    fun onProgress(uploaded: Long, total: Long)
}

/**
 * JNI bridge to the Rust `session` crate.
 *
 * The Rust counterpart lives at `client-sdk/session/src/jni_bridge.rs`
 * and is compiled into `libsession.so` with `--features jni` (see
 * `client-sdk/session/scripts/build-android.sh`). `System.loadLibrary`
 * resolves to that .so via `jniLibs/<abi>/libsession.so`.
 *
 * **ABI-locked.** Method names + signatures here are mirrored by the
 * `Java_ai_origon_sdk_SessionBridge_<methodName>` exports on the Rust
 * side. Renaming here without renaming there will produce
 * `UnsatisfiedLinkError` at first call.
 *
 * Internal — consumers go through `OrigonClient`, which wraps this
 * bridge with Kotlin-idiomatic error handling, coroutines, etc.
 */
internal object SessionBridge {

    init {
        System.loadLibrary("session")
    }

    // ── Lifecycle ────────────────────────────────────────────────────

    @JvmStatic external fun initLogging(filter: String?)

    /** Call statistics for a voice session as JSON, or `null` while there are none. */
    @JvmStatic external fun callStats(handle: Long, id: String): String?

    /**
     * Returns a non-zero opaque handle on success; throws
     * [SessionException] otherwise. Caller owns the handle and must
     * eventually call [destroy].
     */
    @JvmStatic external fun initialize(
        endpoint: String,
        bundleId: String?,
        token: String?,
        userId: String?,
        installationId: String?,
        attributesJson: String?,
        cacheDir: String?,
        modelsDir: String?,
        noiseSuppression: Boolean,
    ): Long

    /**
     * An offer-mode client: it joins only sessions offered out of band (an agent voice chat), each on its
     * offer's own token. It loads no `/config`, opens no chat cache and sends no user id. Returns a
     * non-zero handle or throws [SessionException]; release it with [destroy].
     */
    @JvmStatic external fun initializeForOffers(
        endpoint: String,
        modelsDir: String?,
        noiseSuppression: Boolean,
    ): Long

    /**
     * Turn denoiser noise suppression on or off for the whole process. Builds a
     * capture chain, so call it off the main thread.
     */
    @JvmStatic external fun setNoiseSuppression(enabled: Boolean)

    /** Whether this ABI has the denoiser: `arm64-v8a` and `x86_64`, not `armeabi-v7a`. */
    @JvmStatic external fun noiseSuppressionSupported(): Boolean

    /** `{active, reason}` JSON: what capture's noise suppression is now. */
    @JvmStatic external fun noiseSuppressionState(): String?

    @JvmStatic external fun destroy(handle: Long)

    /**
     * Replace session-level attributes injected as `data.attributes` on
     * subsequent `startCall` / `startChat` calls. Null or empty clears.
     */
    @JvmStatic external fun setAttributes(handle: Long, attributesJson: String?)

    // ── Local getters (read from cached /config body) ────────────────

    @JvmStatic external fun serverConfig(handle: Long): String

    // ── Finite cache/network loaders ─────────────────────────────────

    @JvmStatic external fun configLoaderStart(handle: Long): Long
    @JvmStatic external fun configRetry(handle: Long): Long
    @JvmStatic external fun sessionLoaderStart(handle: Long, id: String, policy: Int): Long
    @JvmStatic external fun directoryLoaderStart(handle: Long, policy: Int): Long
    @JvmStatic external fun directoryPageLoaderStart(
        handle: Long,
        pageSize: Int,
        cursor: String?,
        search: String?,
    ): Long
    @JvmStatic external fun sessionHistoryPageLoaderStart(
        handle: Long,
        id: String,
        pageSize: Int,
        cursor: String?,
    ): Long
    @JvmStatic external fun loaderNext(loader: Long): SessionLoaderResult
    @JvmStatic external fun loaderCancel(loader: Long)
    @JvmStatic external fun loaderFree(loader: Long)
    @JvmStatic external fun removeCachedSession(handle: Long, id: String)
    @JvmStatic external fun clearChatCache(handle: Long)
    @JvmStatic external fun pruneChatCache(handle: Long)
    @JvmStatic external fun clearChatCacheRoot(cacheRoot: String)

    // ── Product-free oRPC client (Program MW) ────────────────────────
    // Bytes only: paths, metadata and payloads belong to the caller.
    // `keys` and `values` are parallel arrays. Errors throw
    // [SessionException] with kind ERROR_ORPC_*.

    /** Blocking: dial the url's host on gw's `orpc-2` :443 and open stream 1. */
    @JvmStatic external fun orpcOpen(
        handle: Long,
        url: String,
        path: String,
        keys: Array<String>,
        values: Array<ByteArray>,
        body: ByteArray,
    ): OrpcCallResult
    /** Blocking: [orpcOpen] without a client; the oRPC session owns its own runtime. */
    @JvmStatic external fun orpcOpenStandalone(
        url: String,
        path: String,
        keys: Array<String>,
        values: Array<ByteArray>,
        body: ByteArray,
    ): OrpcCallResult
    /** Blocking: re-open the session-open stream; null when stale. */
    @JvmStatic external fun orpcReopen(
        orpc: Long,
        path: String,
        keys: Array<String>,
        values: Array<ByteArray>,
        body: ByteArray,
        expectedGeneration: Long,
    ): OrpcCallResult?
    @JvmStatic external fun orpcUnary(
        orpc: Long,
        path: String,
        keys: Array<String>,
        values: Array<ByteArray>,
        body: ByteArray,
        timeoutMs: Int,
    ): ByteArray
    /** Blocking; one caller at a time. */
    @JvmStatic external fun orpcNext(orpc: Long): OrpcNextResult
    @JvmStatic external fun orpcEnd(orpc: Long)
    @JvmStatic external fun orpcCancel(orpc: Long)
    /** Only after every [orpcNext] has returned. */
    @JvmStatic external fun orpcFree(orpc: Long)

    // ── Per-session lifecycle ────────────────────────────────────────

    /**
     * `POST /session/start` — opens a new session, dials its transport.
     * Throws [SessionException] on failure; returns the new session's
     * id, transport URL, and per-session auth token on success.
     *
     * @param sessionId pass an existing session id to resume; null to create new.
     * @param dataJson optional consumer-defined raw JSON payload.
     */
    @JvmStatic external fun startCall(
        handle: Long,
        sessionId: String?,
        dataJson: String?,
    ): StartSessionResponse

    /**
     * Start a chat, sending the visitor's first message as part of the call.
     * [firstMessageJson] is REQUIRED — a `SendMessagePayload` JSON, the same
     * shape [sendMessage] takes.
     *
     * The server reaps a chat that stays silent past its first-message
     * deadline, so an API that opened a session and then waited for a human to
     * type was racing that reap. Carrying the message here makes the race
     * unreachable. A first message that fails to DELIVER does not throw — the
     * session is live and the failure arrives as `MessageUpdated` with
     * `status = failed` while the actor stays live. Pre-admission failure,
     * actor termination and terminal refusal throw; cleanup is generation-bound.
     */
    @JvmStatic external fun startChat(
        handle: Long,
        firstMessageJson: String,
        sessionId: String?,
        dataJson: String?,
    ): StartSessionResponse

    /** Passive, newest-first retained-chat restore with per-id outcomes. */
    @JvmStatic external fun restoreActiveChats(handle: Long): Array<ai.origon.sdk.bridge.RestoreResult>

    /** Retained-chat open with named authority. */
    @JvmStatic external fun openChat(
        handle: Long,
        sessionId: String,
        intent: Int,
    ): StartSessionResponse

    /**
     * Attach to a session whose start-session response was obtained out
     * of band (multi-device handoff, deeplink, persisted session).
     * Skips the HTTPS call and dials the transport directly.
     */
    @JvmStatic external fun joinCall(
        handle: Long,
        sessionId: String,
        url: String,
        token: String,
    )

    /**
     * Attach to an existing chat obtained out of band — the agent /
     * chat-offered path. Takes NO first message, unlike [startChat]: joining
     * is entering a room whose first-message gate is ALREADY released, which
     * is why this participant is being offered the conversation.
     */
    @JvmStatic external fun joinChat(
        handle: Long,
        sessionId: String,
        url: String,
        token: String,
    )

    @JvmStatic external fun endChat(handle: Long, id: String)
    @JvmStatic external fun endSession(handle: Long, id: String)
    @JvmStatic external fun endAllSessions(handle: Long)

    // ── Push notifications ───────────────────────────────────────────

    /**
     * `POST /push/register`. [token] is the FCM token; [provider] is
     * `"fcm"`; [environment] is unused for FCM and passed as null.
     * Returns the opaque endpoint generation.
     */
    @JvmStatic external fun registerPush(
        handle: Long,
        token: String,
        provider: String,
        environment: String?,
    ): String

    /** Generation-bound `POST /push/unregister`. */
    @JvmStatic external fun unregisterPush(
        handle: Long,
        token: String,
        provider: String,
        environment: String?,
        generation: String,
    )

    // ── Voice controls ───────────────────────────────────────────────

    @JvmStatic external fun setMute(handle: Long, id: String, muted: Boolean)
    @JvmStatic external fun sendDtmf(handle: Long, id: String, digit: Char)
    @JvmStatic external fun setMuteAll(handle: Long, muted: Boolean)

    @JvmStatic external fun subscribeAudioLevels(handle: Long, sessionId: String): Long
    @JvmStatic external fun nextAudioLevels(subscription: Long): AudioLevelsNextBridge
    @JvmStatic external fun cancelAudioLevels(subscription: Long)
    @JvmStatic external fun freeAudioLevels(subscription: Long)

    /** Override the audio output route. [route] is one of `AUDIO_OUTPUT_*`. */
    @JvmStatic external fun setAudioOutput(handle: Long, route: Int)

    // ── Chat ─────────────────────────────────────────────────────────

    /**
     * POST `<sessionUrl>/message`. `payloadJson` is a JSON-encoded
     * [SendMessagePayload]; pass `null` for an empty payload. Returns
     * the server-issued [Message] as a JSON string for the high-level
     * wrapper to decode.
     */
    @JvmStatic external fun sendMessage(handle: Long, id: String, payloadJson: String?): String

    /** Register a keystroke. The SDK debounces outbound `/typing` POSTs. */
    @JvmStatic external fun notifyTyping(handle: Long, id: String)

    /** Force outbound typing state to "off" immediately. */
    @JvmStatic external fun stopTyping(handle: Long, id: String)

    // ── Attachments ──────────────────────────────────────────────────

    /**
     * Upload a file as an attachment against the WIDGET the handle was
     * created against. MIME is auto-detected by the SDK from the content
     * + [name]; the caller does not pass a content type.
     *
     * There is NO session argument and no session prerequisite — an
     * attachment can be the first thing a visitor sends.
     *
     * **Path-based, streamed from disk.** The SDK opens the file at
     * [path] off-thread (smol `blocking`) inside its own process and
     * streams it through lumen's multipart encoder — the body is
     * never fully resident in memory, safe for arbitrarily large
     * files. Blocking — performs the HTTPS multipart POST on the
     * calling thread. Use from [Dispatchers.IO] (the [OrigonClient]
     * wrapper does this automatically).
     *
     * [path] must be a filesystem location the process can open
     * directly. `context.cacheDir` / `context.filesDir` paths work
     * without permissions. `content://` URIs are NOT openable —
     * callers must copy them into one of those directories first
     * (the high-level `OrigonClient.uploadAttachment(uri, ...)`
     * convenience wrapper does this automatically).
     *
     * [uploadId] is a caller-supplied opaque correlation key. Pass the
     * same value to [cancelUpload] to cancel this upload before it completes.
     * Completed attachments are immutable; removing one from a draft is
     * local UI state only. [uploadId] must be unique across active uploads.
     *
     * [progressCb] is optional. When provided, its `onProgress` fires
     * from a Rust worker thread (see [UploadProgressCallback]).
     *
     * Returns the server-issued [Attachment] as a JSON string. Throws
     * [SessionException] with `kind = ERROR_OTHER` for filesystem
     * errors (ENOENT, EACCES, etc.), `kind = ERROR_ATTACHMENT` for
     * precheck failures (`empty_file`, `policy_unsupported_type`,
     * `policy_type_disabled`, `policy_too_large`), `kind = ERROR_HTTP`
     * / `ERROR_SERVER_UNAVAILABLE` for wire failures, or `kind =
     * ERROR_CANCELLED` when cancelled via [cancelUpload].
     */
    @JvmStatic external fun uploadAttachment(
        handle: Long,
        uploadId: String,
        path: String,
        name: String,
        progressCb: UploadProgressCallback?,
    ): String

    /**
     * Cancel an in-flight upload by its caller-supplied [uploadId].
     * Returns true when an active upload was cancelled, false if it already
     * settled, was cancelled, or never started. Purely local: no network call
     * or completed-attachment deletion. Matches native JNI (JLjava/lang/String;)Z.
     */
    @JvmStatic external fun cancelUpload(handle: Long, uploadId: String): Boolean

    // ── Active sessions snapshot ─────────────────────────────────────

    /**
     * Returns `[[id, "voice"|"chat"], ...]` — one inner array per
     * active session. Empty array if none.
     */
    @JvmStatic external fun activeSessionIds(handle: Long): Array<Array<String>>

    // ── Event polling ────────────────────────────────────────────────

    /**
     * Non-blocking. Returns null if no event is ready; otherwise a
     * populated [SessionEvent] whose `kind` field selects which
     * variant-specific fields are meaningful.
     */
    @JvmStatic external fun pollEvent(handle: Long): SessionEvent?

    // ── Discriminant constants (mirrored from Rust) ──────────────────

    // Audio output route — see SessionBridge.setAudioOutput(route: Int).
    const val AUDIO_OUTPUT_DEFAULT = 0
    const val AUDIO_OUTPUT_SPEAKER = 1
    const val AUDIO_OUTPUT_BLUETOOTH = 2

    // SessionControl — value of SessionEvent.control on CONTROL_UPDATED.
    const val CONTROL_AI = 0
    const val CONTROL_USER = 1

    const val LOAD_CACHE_THEN_NETWORK = 0
    const val LOAD_NETWORK_ONLY = 1
    const val LOAD_CACHE_ONLY = 2
    const val LOADER_UPDATE = 1
    const val LOADER_END = 2
    const val LOADER_ERROR = 3
    const val LOADER_CANCELLED = 4
    const val AUDIO_LEVELS_UPDATE = 1
    const val AUDIO_LEVELS_END = 2
    const val AUDIO_LEVELS_CANCELLED = 3
    const val CHAT_ACCESS_PASSIVE = 0
    const val CHAT_ACCESS_EXPLICIT_NAVIGATION = 1
    const val CHAT_ACCESS_NOTIFICATION = 2

    // Event discriminants — value of SessionEvent.kind.
    const val EVENT_MESSAGE_ADDED = 1
    const val EVENT_MESSAGE_UPDATED = 2
    const val EVENT_SESSION_UPDATED = 3
    const val EVENT_CONTROL_UPDATED = 4
    const val EVENT_TYPING = 6
    const val EVENT_CONNECTED = 7
    const val EVENT_RECONNECTING = 8
    const val EVENT_RECONNECTED = 9
    const val EVENT_PEER_ATTACHED = 10
    const val EVENT_PEER_DETACHED = 11
    const val EVENT_DISCONNECTED = 12
    const val EVENT_CALL_ERROR = 13
    const val EVENT_AUDIO_ROUTE_CHANGED = 14

    /** Chat session ended cleanly by server signal — `messageJson` carries
     *  the `{reason, acw?}` payload as JSON. No `EVENT_DISCONNECTED`
     *  follows. Mirrors `SESSION_EVENT_CHAT_SESSION_ENDED` in `jni_bridge.rs`. */
    const val EVENT_CHAT_SESSION_ENDED = 15

    /** Capture's noise suppression changed — `messageJson` carries
     *  `{active, reason}`. Mirrors `SESSION_EVENT_NOISE_SUPPRESSION_CHANGED`. */
    const val EVENT_NOISE_SUPPRESSION_CHANGED = 16

    // Error discriminants — value of SessionException.kind.
    const val ERROR_NOT_INITIALIZED = 1
    const val ERROR_NO_SESSION = 2
    const val ERROR_SESSION = 3
    const val ERROR_MISSING_FIELD = 4
    const val ERROR_SERVER_UNAVAILABLE = 5
    const val ERROR_HTTP = 6
    const val ERROR_ATTACHMENT = 7
    const val ERROR_OTHER = 8
    /** Upload was cancelled via `cancelUpload(...)` using the same
     *  `uploadId` passed to `uploadAttachment(...)`. Only fires on
     *  `uploadAttachment`. */
    const val ERROR_CANCELLED = 9
    const val ERROR_CHAT_REFUSED = 10
    const val ERROR_CHAT_END = 11 // code: pending or unconfirmed
    const val ERROR_ORPC_REJECTED = 12 // code: numeric orpc code (decimal), message: reason
    const val ERROR_ORPC_UNAVAILABLE = 13
    const val ERROR_ORPC_TIMEOUT = 14
    const val ERROR_ORPC_INVALID = 15

    const val ORPC_NEXT_FRAME = 1
    const val ORPC_NEXT_STREAM_ENDED = 2
    const val ORPC_NEXT_STATUS = 3
    const val ORPC_NEXT_TERMINAL = 4
    const val ORPC_NEXT_CLOSED = 5
    const val ORPC_NEXT_CANCELLED = 6

    const val ORPC_STATUS_CONNECTING = 0
    const val ORPC_STATUS_LIVE = 1
    const val ORPC_STATUS_RECONNECTING = 2

    const val ORPC_TERMINAL_ENDED = 1
    const val ORPC_TERMINAL_SESSION_ENDED = 2
    const val ORPC_TERMINAL_OVERFLOW = 3

    // Disconnect reason discriminants — value of SessionEvent.disconnectReasonKind.
    const val DISCONNECT_REASON_LOCAL_CLOSE = 1
    const val DISCONNECT_REASON_NETWORK_LOSS = 2
    const val DISCONNECT_REASON_ENDPOINT_NOT_PROVISIONED = 3
    const val DISCONNECT_REASON_ENDPOINT_ALREADY_CONNECTED = 4
    const val DISCONNECT_REASON_TOKEN_INVALID = 5
    const val DISCONNECT_REASON_TOKEN_EXPIRED = 6
    const val DISCONNECT_REASON_TOKEN_REPLAYED = 7
    const val DISCONNECT_REASON_PROTOCOL_VIOLATION = 8
    const val DISCONNECT_REASON_CAPABILITY_MISSING = 9
    const val DISCONNECT_REASON_ILLEGAL_STATE = 10
    const val DISCONNECT_REASON_RESOURCE_EXHAUSTED = 11
    /** Retired with the v1 media wire: never produced; the number is not reused. */
    const val DISCONNECT_REASON_REPLAY_LOST = 12
    const val DISCONNECT_REASON_SERVER_CLOSED = 13
    const val DISCONNECT_REASON_TRANSPORT_CLOSED = 14
    /** Server ended the session (ms-signal `Error` 10 or close 19) — bridge
     *  collapse, controller destroy, idle-GC reap or drain. Terminal; a
     *  transport close follows. Mirrors `SESSION_DISCONNECT_REASON_SESSION_ENDED` in the
     *  Rust JNI bridge (`apps/sdk/session/src/jni_bridge.rs`). */
    const val DISCONNECT_REASON_SESSION_ENDED = 15
    /** The server speaks another media protocol version (ms-signal
     *  `UpdateRequired`, or a dial refused at ALPN `orgn-media/2`). Terminal;
     *  the app must update. Mirrors `SESSION_DISCONNECT_REASON_UPDATE_REQUIRED`
     *  in the Rust JNI bridge (`apps/sdk/session/src/jni_bridge.rs`). */
    const val DISCONNECT_REASON_UPDATE_REQUIRED = 16
}
