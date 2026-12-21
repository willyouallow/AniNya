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
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation {
        runCatching { cancel() }
    }
    enqueue(
        object : Callback {
            override fun onResponse(call: Call, response: Response) {
                if (!continuation.isActive) {
                    runCatching { response.close() }
                    return
                }
                continuation.resume(response) { _, value, _ ->
                    runCatching { value.close() }
                }
            }

            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) {
                    continuation.resumeWithException(e)
                }
            }
        },
    )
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
    val unsubscribed = AtomicBoolean(false)
    val requestArbiter = object : AtomicBoolean(), Producer, Subscription {
        override fun request(n: Long) {
            if (n <= 0L || !compareAndSet(false, true)) return
            if (unsubscribed.get() || subscriber.isUnsubscribed) {
                runCatching { call.cancel() }
                return
            }
            call.enqueue(
                object : Callback {
                    override fun onResponse(call: Call, response: Response) {
                        if (unsubscribed.get() || subscriber.isUnsubscribed) {
                            runCatching { response.close() }
                            return
                        }
                        try {
                            subscriber.onNext(response)
                            if (!subscriber.isUnsubscribed) {
                                subscriber.onCompleted()
                            }
                        } catch (t: Throwable) {
                            runCatching { response.close() }
                            if (!subscriber.isUnsubscribed) {
                                subscriber.onError(t)
                            }
                        }
                    }

                    override fun onFailure(call: Call, e: IOException) {
                        if (!unsubscribed.get() && !subscriber.isUnsubscribed) {
                            subscriber.onError(e)
                        }
                    }
                },
            )
        }

        override fun unsubscribe() {
            if (unsubscribed.compareAndSet(false, true)) {
                runCatching { call.cancel() }
            }
        }

        override fun isUnsubscribed(): Boolean = unsubscribed.get() || call.isCanceled()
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
    val subRef = AtomicReference<Subscription?>(null)
    val cancelled = AtomicBoolean(false)
    cont.invokeOnCancellation {
        cancelled.set(true)
        subRef.getAndSet(null)?.unsubscribe()
    }
    val sub = single().subscribe(
        object : Subscriber<T>() {
            override fun onCompleted() = Unit
            override fun onError(e: Throwable) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onNext(t: T) {
                if (cont.isActive) {
                    cont.resume(t) { _, value, _ ->
                        if (value is Response) runCatching { value.close() }
                    }
                } else if (t is Response) {
                    runCatching { t.close() }
                }
            }
        },
    )
    if (cancelled.get()) {
        sub.unsubscribe()
    } else {
        subRef.set(sub)
        if (cancelled.get()) {
            subRef.getAndSet(null)?.unsubscribe()
        }
    }
}

class HttpException(val code: Int) : IllegalStateException("HTTP error $code")
