package com.visteon.connect.data.network

import com.visteon.connect.domain.repository.ServiceException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object HttpClients {
    /** One shared client per process: connection pooling, sane timeouts, identifying User-Agent. */
    fun create(userAgent: String): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build())
        }
        .build()
}

/** Cancellable suspend wrapper: cancelling the coroutine cancels the HTTP call. */
suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) = cont.resume(response)
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }
    })
}

/** Executes a request and returns the body text, mapping failures to user-readable [ServiceException]s. */
suspend fun OkHttpClient.fetch(
    request: Request,
    service: String,
    errorMessage: (code: Int, body: String) -> String? = { _, _ -> null },
): String {
    val response = try {
        newCall(request).await()
    } catch (e: UnknownHostException) {
        throw ServiceException("No internet connection, or $service host not found", e)
    } catch (e: SocketTimeoutException) {
        throw ServiceException("$service timed out", e)
    } catch (e: IOException) {
        throw ServiceException("Couldn't reach $service: ${e.message ?: "network error"}", e)
    }
    response.use { r ->
        val body = r.body?.string().orEmpty()
        if (!r.isSuccessful) {
            val detail = errorMessage(r.code, body)
            throw ServiceException(detail ?: "$service error (HTTP ${r.code})")
        }
        return body
    }
}

/** Parses a base URL from settings and appends a path; null if the URL is not a valid http(s) URL. */
fun baseUrl(base: String, path: String): HttpUrl.Builder? {
    val url = base.trim().trimEnd('/').toHttpUrlOrNull() ?: return null
    return url.newBuilder().apply {
        path.trim('/').split('/').filter { it.isNotEmpty() }.forEach { addPathSegment(it) }
    }
}
