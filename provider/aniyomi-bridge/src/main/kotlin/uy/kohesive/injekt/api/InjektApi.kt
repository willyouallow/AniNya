package uy.kohesive.injekt.api

import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type

interface TypeReference<T> {
    val type: Type
}

abstract class FullTypeReference<T> : TypeReference<T> {
    override val type: Type = (javaClass.genericSuperclass as ParameterizedType).actualTypeArguments[0]
}

interface InjektFactory {
    fun <T : Any> getInstance(forType: Type): T
    fun <T : Any> getKeyedInstance(forType: Type, key: Any): T

    fun <T : Any> get(forType: TypeReference<T>): T = getInstance(forType.type)
    fun <T : Any> get(forType: TypeReference<T>, key: Any): T = getKeyedInstance(forType.type, key)
}

interface InjektRegistrar {
    fun <T : Any> addSingleton(forType: TypeReference<T>, singleInstance: T)
    fun <T : Any> addSingletonFactory(forType: TypeReference<T>, factoryCalledOnce: () -> T)
    fun <T : Any> addPerKeyFactory(forType: TypeReference<T>, factoryCalledPerKey: (Any) -> T)
}

interface InjektScope : InjektFactory, InjektRegistrar

inline fun <reified T : Any> InjektFactory.get(): T = get(object : FullTypeReference<T>() {})

inline fun <reified T : Any> InjektFactory.get(key: Any): T = get(object : FullTypeReference<T>() {}, key)

inline fun <reified T : Any> InjektRegistrar.addSingleton(singleInstance: T) {
    addSingleton(object : FullTypeReference<T>() {}, singleInstance)
}

inline fun <reified T : Any> InjektRegistrar.addSingletonFactory(noinline factoryCalledOnce: () -> T) {
    addSingletonFactory(object : FullTypeReference<T>() {}, factoryCalledOnce)
}
