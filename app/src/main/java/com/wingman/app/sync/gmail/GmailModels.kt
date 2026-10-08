package com.wingman.app.sync.gmail

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// The parts of the Gmail REST API's JSON that sync reads (users.messages.list / get, users.getProfile, errors).
// Everything else in a response is ignored. Plain Kotlin, unit tested against fixture responses.

/** `users.messages.list`. */
@Serializable
data class MessageList(
    val messages: List<MessageRef> = emptyList(),
    val nextPageToken: String? = null,
    val resultSizeEstimate: Long? = null,
)

@Serializable
data class MessageRef(val id: String, val threadId: String? = null)

/** `users.messages.get` with `format=full`. [internalDate] is epoch millis as a string. */
@Serializable
data class GmailMessage(
    val id: String,
    val threadId: String? = null,
    val labelIds: List<String> = emptyList(),
    val snippet: String = "",
    val internalDate: String? = null,
    val payload: MessagePart? = null,
    val sizeEstimate: Long? = null,
)

/** A MIME part. [body] data is base64url; a big part has an [PartBody.attachmentId] instead of data. */
@Serializable
data class MessagePart(
    val partId: String? = null,
    val mimeType: String = "",
    val filename: String = "",
    val headers: List<Header> = emptyList(),
    val body: PartBody? = null,
    val parts: List<MessagePart> = emptyList(),
)

@Serializable
data class Header(val name: String, val value: String)

@Serializable
data class PartBody(val size: Long = 0, val data: String? = null, val attachmentId: String? = null)

/** `users.getProfile`: the signed-in address (AuthorizationResult doesn't carry it). */
@Serializable
data class GmailProfile(val emailAddress: String, val historyId: String? = null)

/** Google's error envelope: `{"error": {"code": 403, "message": "...", "errors": [{"reason": "..."}]}}`. */
@Serializable
data class ErrorEnvelope(val error: ErrorBody? = null)

@Serializable
data class ErrorBody(
    val code: Int? = null,
    val message: String? = null,
    val status: String? = null,
    val errors: List<ErrorItem> = emptyList(),
)

@Serializable
data class ErrorItem(val reason: String? = null, val domain: String? = null, val message: String? = null)

object GmailJson {
    val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    fun list(body: String): MessageList = json.decodeFromString(MessageList.serializer(), body)

    fun message(body: String): GmailMessage = json.decodeFromString(GmailMessage.serializer(), body)

    fun profile(body: String): GmailProfile = json.decodeFromString(GmailProfile.serializer(), body)

    /** The first error reason ("rateLimitExceeded", "insufficientPermissions"), or null if the body isn't one. */
    fun errorReason(body: String): String? = try {
        json.decodeFromString(ErrorEnvelope.serializer(), body).error?.let { e ->
            e.errors.firstNotNullOfOrNull { it.reason } ?: e.status
        }
    } catch (e: Exception) {
        null
    }
}
