package ai.antigem.data.agent.acp

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Implemented by the private local adapter. No arbitrary URLs or wire methods. */
internal interface AcpBridge {
    val connection: String
    fun isCurrent(): Boolean = true
    suspend fun post(action: String, body: JsonObject): JsonElement
}

internal class AcpFailure(val reason: String) : IOException("ACP request unavailable")

internal class AcpHttp(
    base: String,
    override val connection: String,
    client: OkHttpClient,
    private val current: () -> Boolean,
) : AcpBridge {
    override fun isCurrent() = current()
    private val root = base.toHttpUrl().also {
        require(it.scheme == "http" && it.host in setOf("127.0.0.1", "::1") && it.encodedPath == "/" &&
            it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null)
    }
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).readTimeout(35, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            if (!current()) throw AcpFailure("stale")
            chain.proceed(chain.request())
        }.build()

    private val setup by lazy { http.newBuilder().readTimeout(12, TimeUnit.MINUTES).callTimeout(12, TimeUnit.MINUTES).build() }

    override suspend fun post(action: String, body: JsonObject): JsonElement {
        require(action.matches(Regex("[a-z_]+")) && current())
        val request = Request.Builder().url(root.newBuilder().addPathSegments("api/acp").addPathSegment(action).build())
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return suspendCancellableCoroutine { cont ->
            // Activation and managed profile reviews also re-read and hash the
            // complete package tree. A client timeout must never retry a launch.
            val document = body.obj("input").obj("document")
            val verifiesFiles = action.startsWith("profile_") && document.field("managed").isNotBlank()
            val longerStartup = action in setOf("profile_start", "profile_test", "profile_history", "profile_options") &&
                (document.obj("timeouts").field("startup").toIntOrNull() ?: 0) > 30
            val client = if (verifiesFiles || longerStartup || action in setOf("account_login", "account_logout",
                    "install_acquire", "install_stage", "install_verify", "install_activate", "install_rollback")) setup else http
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(AcpFailure("offline"))
                override fun onResponse(call: Call, response: Response) {
                    val parsed = try {
                        response.use {
                            if (!current()) throw AcpFailure("stale")
                            val source = it.body?.source() ?: throw AcpFailure("empty")
                            if (source.request(10L * 1024 * 1024 + 1)) throw AcpFailure("limit")
                            val data = Json.parseToJsonElement(source.readUtf8())
                            if (!it.isSuccessful) throw AcpFailure(data.jsonObject["error"]?.jsonPrimitive?.content ?: "offline")
                            data
                        }
                    } catch (e: Exception) {
                        cont.resumeWithException(e as? AcpFailure ?: AcpFailure("invalid_result"))
                        return
                    }
                    cont.resume(parsed)
                }
            })
        }
    }
}

internal suspend fun AcpBridge.request(action: String, viewer: JsonObject? = null, fields: JsonObjectBuilder.() -> Unit = {}) =
    post(action, buildJsonObject {
        put("contract", 1)
        if (viewer != null) put("viewer", viewer)
        fields()
    })

internal fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.let {
    require(it.isString && it.content.isNotBlank())
    it.content
}
