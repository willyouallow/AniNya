package com.aninya.core.common

import com.aninya.core.common.R as TextRes
import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Immutable identity captured by each screen or worker at construction. */
class LocalProfile internal constructor(val id: String, val name: String) {
    private val instances = mutableMapOf<Class<*>, Any>()
    val isDefault: Boolean get() = id == DEFAULT_ID

    init {
        require(isDefault || UUID.fromString(id).toString() == id)
    }

    // FileProvider exposes individual files under files/downloads only.
    fun downloadDirectory(filesDir: java.io.File): java.io.File {
        val root = java.io.File(filesDir, "downloads")
        return if (isDefault) root else java.io.File(root, "profiles/$id")
    }

    fun scopedName(base: String): String = if (isDefault) base else "${base}_$id"

    @Synchronized
    fun <T : Any> shared(type: Class<T>, create: () -> T): T =
        requireNotNull(type.cast(instances.getOrPut(type, create)))

    companion object {
        const val DEFAULT_ID = "main"
        const val WORK_KEY = "aninya_profile"
    }
}

@Singleton
class LocalProfiles @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("local_profiles", Context.MODE_PRIVATE)
    private val default = LocalProfile(LocalProfile.DEFAULT_ID, appText(TextRes.string.aninya_main))
    private val all = mutableMapOf(default.id to default).apply {
        for ((key, value) in prefs.all) {
            if (key.startsWith("name_") && value is String) {
                val id = key.removePrefix("name_")
                put(id, LocalProfile(id, value))
            }
        }
    }
    private val current = MutableStateFlow(all[prefs.getString("active", null)] ?: default)
    val active = current.asStateFlow()

    // Hilt resolves dependencies synchronously. A delayed request must keep its original
    // profile even after the active profile changes or Android recreates a worker.
    private val constructing = ThreadLocal<LocalProfile>()
    fun forInjection(): LocalProfile = constructing.get() ?: current.value

    @Synchronized
    fun list(): List<LocalProfile> = all.values.toList()

    fun <T> forProfile(id: String?, create: () -> T): T? {
        val profile = synchronized(this) { all[id ?: LocalProfile.DEFAULT_ID] } ?: return null
        val previous = constructing.get()
        return try {
            constructing.set(profile)
            create()
        } finally {
            if (previous == null) constructing.remove() else constructing.set(previous)
        }
    }

    @Synchronized
    fun select(id: String): Boolean {
        val profile = all[id] ?: return false
        if (!prefs.edit().putString("active", id).commit()) return false
        current.value = profile
        return true
    }

    @Synchronized
    fun createAndSelect(name: String): Boolean {
        val clean = name.trim()
        if (clean.length !in 1..40 || all.values.any { it.name.equals(clean, true) }) return false
        val id = UUID.randomUUID().toString()
        val profile = LocalProfile(id, clean)
        if (!prefs.edit().putString("name_$id", clean).putString("active", id).commit()) return false
        all[id] = profile
        current.value = profile
        return true
    }
}

@Module
@InstallIn(SingletonComponent::class)
object LocalProfileModule {
    @Provides
    fun profile(profiles: LocalProfiles): LocalProfile = profiles.forInjection()
}
