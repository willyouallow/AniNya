package uy.kohesive.injekt.api

import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type

interface TypeReference<T> {
    val type: Type
}

class ClassTypeReference<T>(override val type: Type) : TypeReference<T>

abstract class FullTypeReference<T> : TypeReference<T> {
    override val type: Type = (javaClass.genericSuperclass as ParameterizedType).actualTypeArguments[0]
}

interface InjektFactory {
    fun <T : Any> getInstance(forType: Type): T
    fun <T : Any> getInstanceOrElse(forType: Type, default: T): T =
        runCatching { getInstance<T>(forType) }.getOrDefault(default)
    fun <T : Any> getInstanceOrElse(forType: Type, default: () -> T): T =
        runCatching { getInstance<T>(forType) }.getOrElse { default() }
    fun <T : Any> getKeyedInstance(forType: Type, key: Any): T
    fun <T : Any> getKeyedInstanceOrElse(forType: Type, key: Any, default: T): T =
        runCatching { getKeyedInstance<T>(forType, key) }.getOrDefault(default)
    fun <T : Any> getKeyedInstanceOrElse(forType: Type, key: Any, default: () -> T): T =
        runCatching { getKeyedInstance<T>(forType, key) }.getOrElse { default() }
    fun <T : Any> getFactory(forType: Type): () -> T = { getInstance(forType) }

    fun <T : Any> get(forType: TypeReference<T>): T = getInstance(forType.type)
    fun <T : Any> get(forType: TypeReference<T>, key: Any): T = getKeyedInstance(forType.type, key)
}

interface InjektRegistrar {
    fun <T : Any> addSingleton(forType: TypeReference<T>, singleInstance: T)
    fun <T : Any> addSingletonFactory(forType: TypeReference<T>, factoryCalledOnce: () -> T)
    fun <T : Any> addFactory(forType: TypeReference<T>, factoryCalledEveryTime: () -> T)
    fun <T : Any> addPerKeyFactory(forType: TypeReference<T>, factoryCalledPerKey: (Any) -> T)
}

open class InjektScope : InjektFactory, InjektRegistrar {
    override fun <T : Any> getInstance(forType: Type): T {
        throw UnsupportedOperationException("InjektScope.getInstance must be overridden")
    }

    override fun <T : Any> getKeyedInstance(forType: Type, key: Any): T {
        throw UnsupportedOperationException("InjektScope.getKeyedInstance must be overridden")
    }

    override fun <T : Any> addSingleton(forType: TypeReference<T>, singleInstance: T) {
        throw UnsupportedOperationException("InjektScope.addSingleton must be overridden")
    }

    override fun <T : Any> addSingletonFactory(forType: TypeReference<T>, factoryCalledOnce: () -> T) {
        throw UnsupportedOperationException("InjektScope.addSingletonFactory must be overridden")
    }

    override fun <T : Any> addFactory(forType: TypeReference<T>, factoryCalledEveryTime: () -> T) {
        throw UnsupportedOperationException("InjektScope.addFactory must be overridden")
    }

    override fun <T : Any> addPerKeyFactory(forType: TypeReference<T>, factoryCalledPerKey: (Any) -> T) {
        throw UnsupportedOperationException("InjektScope.addPerKeyFactory must be overridden")
    }
}

abstract class InjektMain {
    init {
        uy.kohesive.injekt.Injekt.registerInjectables()
    }
    abstract fun InjektRegistrar.registerInjectables()
}

inline fun <reified T : Any> InjektFactory.get(): T = get(object : FullTypeReference<T>() {})

inline fun <reified T : Any> InjektFactory.get(key: Any): T = get(object : FullTypeReference<T>() {}, key)

inline fun <reified T : Any> InjektRegistrar.addSingleton(singleInstance: T) {
    addSingleton(object : FullTypeReference<T>() {}, singleInstance)
}

inline fun <reified T : Any> InjektRegistrar.addSingletonFactory(noinline factoryCalledOnce: () -> T) {
    addSingletonFactory(object : FullTypeReference<T>() {}, factoryCalledOnce)
}

inline fun <reified T : Any> InjektRegistrar.addFactory(noinline factoryCalledEveryTime: () -> T) {
    addFactory(object : FullTypeReference<T>() {}, factoryCalledEveryTime)
}

inline fun <reified T : Any, K : Any> InjektRegistrar.addPerKeyFactory(noinline factoryCalledPerKey: (K) -> T) {
    @Suppress("UNCHECKED_CAST")
    addPerKeyFactory(object : FullTypeReference<T>() {}) { key -> factoryCalledPerKey(key as K) }
}
