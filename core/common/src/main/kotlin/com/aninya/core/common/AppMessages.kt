package com.aninya.core.common

import android.content.res.Resources
import java.util.ServiceLoader

/** For worker, model and error messages outside Compose. Screens use LocalResources directly. */
fun appText(id: Int, vararg args: Any?): String = AppMessages.resolve(id, args)

fun interface MessageResolver {
    fun resolve(id: Int, args: Array<out Any?>): String
}

object AppMessages {
    @Volatile
    private var android: MessageResolver? = null

    fun install(resources: Resources) {
        android = MessageResolver { id, args ->
            if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args)
        }
    }

    // JVM tests supply a classpath implementation backed by the same resource XML.
    private val standalone by lazy { ServiceLoader.load(MessageResolver::class.java).single() }

    internal fun resolve(id: Int, args: Array<out Any?>): String = (android ?: standalone).resolve(id, args)
}
