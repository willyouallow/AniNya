@file:JvmName("InjektKt")

package uy.kohesive.injekt

import uy.kohesive.injekt.api.FullTypeReference
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.TypeReference
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.util.concurrent.ConcurrentHashMap

/**
 * Минимальный бинарно-совместимый runtime-shim `uy.kohesive.injekt`,
 * через который Aniyomi-расширения (в т.ч. keiyoushi/utils) получают Application,
 * NetworkHelper, kotlinx.serialization.json.Json и ProtoBuf.
 */
val Injekt: InjektScope = DefaultInjektScope()

inline fun <reified T : Any> injectLazy(): Lazy<T> = lazy { Injekt.get(fullType<T>()) }

inline fun <reified T : Any> injectLazy(key: Any): Lazy<T> = lazy { Injekt.get(fullType<T>(), key) }

inline fun <reified T : Any> fullType(): FullTypeReference<T> = object : FullTypeReference<T>() {}

internal class DefaultInjektScope : InjektScope() {
    private val singletons = ConcurrentHashMap<Type, () -> Any>()
    private val perKeyFactories = ConcurrentHashMap<Type, (Any) -> Any>()
    private val keyedInstances = ConcurrentHashMap<Pair<Type, Any>, Any>()

    override fun <T : Any> getInstance(forType: Type): T {
        val factory = singletons[forType]
            ?: error("Injekt: no registered instance for type $forType")
        @Suppress("UNCHECKED_CAST")
        return factory() as T
    }

    override fun <T : Any> getKeyedInstance(forType: Type, key: Any): T {
        val cacheKey = forType to key
        val existing = keyedInstances[cacheKey]
        if (existing != null) {
            @Suppress("UNCHECKED_CAST")
            return existing as T
        }
        val factory = perKeyFactories[forType]
            ?: error("Injekt: no registered factory for type $forType with key $key")
        val created = factory(key)
        keyedInstances[cacheKey] = created
        @Suppress("UNCHECKED_CAST")
        return created as T
    }

    override fun <T : Any> addSingleton(forType: TypeReference<T>, singleInstance: T) {
        singletons[forType.type] = { singleInstance }
    }

    override fun <T : Any> addSingletonFactory(forType: TypeReference<T>, factoryCalledOnce: () -> T) {
        val lazyVal = lazy(factoryCalledOnce)
        singletons[forType.type] = { lazyVal.value }
    }

    override fun <T : Any> addFactory(forType: TypeReference<T>, factoryCalledEveryTime: () -> T) {
        singletons[forType.type] = factoryCalledEveryTime
    }

    override fun <T : Any> addPerKeyFactory(forType: TypeReference<T>, factoryCalledPerKey: (Any) -> T) {
        perKeyFactories[forType.type] = factoryCalledPerKey
    }
}
