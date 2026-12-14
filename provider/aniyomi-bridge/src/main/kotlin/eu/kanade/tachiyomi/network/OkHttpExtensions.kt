@file:JvmName("OkHttpExtensionsKt")

package eu.kanade.tachiyomi.network

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import rx.Observable
import rx.Producer
import rx.Subscriber
import rx.Subscription
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    enqueue(
        object : Callback {
            override fun onResponse(call: Call, response: Response) {
                if (!continuation.isActive) {
                    response.close()
                    return
                }
                continuation.resume(response)
            }

            override fun onFailure(call: Call, e: IOException) {
                if (!continuation.isCancelled) {
                    continuation.resumeWithException(e)
                }
            }
        },
    )
    continuation.invokeOnCancellation {
        runCatching { cancel() }
    }
}

suspend fun Call.awaitSuccess(): Response {
    val response = await()
    if (!response.isSuccessful) {
        val code = response.code
        response.close()
        throw HttpException(code)
    }
    return response
}

fun Call.asObservable(): Observable<Response> = Observable.unsafeCreate { subscriber ->
    val call = clone()
    val requestArbiter = object : AtomicBoolean(), Producer, Subscription {
        override fun request(n: Long) {
            if (n == 0L || !compareAndSet(false, true)) return
            try {
                val response = call.execute()
                if (!subscriber.isUnsubscribed) {
                    subscriber.onNext(response)
                    subscriber.onCompleted()
                } else {
                    response.close()
                }
            } catch (e: Exception) {
                if (!subscriber.isUnsubscribed) {
                    subscriber.onError(e)
                }
            }
        }

        override fun unsubscribe() {
            call.cancel()
        }

        override fun isUnsubscribed(): Boolean = call.isCanceled()
    }
    subscriber.add(requestArbiter)
    subscriber.setProducer(requestArbiter)
}

fun Call.asObservableSuccess(): Observable<Response> = asObservable().doOnNext { response ->
    if (!response.isSuccessful) {
        val code = response.code
        response.close()
        throw HttpException(code)
    }
}

fun Call.asObservableNoBackpressure(): Observable<Response> = asObservable()

suspend fun <T> Observable<T>.awaitSingle(): T = suspendCancellableCoroutine { cont ->
    val sub = single().subscribe(
        object : Subscriber<T>() {
            override fun onCompleted() = Unit
            override fun onError(e: Throwable) {
                if (cont.isActive) cont.resumeWithException(e)
            }
            override fun onNext(t: T) {
                if (cont.isActive) cont.resume(t)
            }
        },
    )
    cont.invokeOnCancellation { sub.unsubscribe() }
}

class HttpException(val code: Int) : IllegalStateException("HTTP error $code")
