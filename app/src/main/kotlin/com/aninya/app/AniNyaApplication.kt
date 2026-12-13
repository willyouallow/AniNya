package com.aninya.app

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class AniNyaApplication : Application(), SingletonImageLoader.Factory {

    @Inject
    lateinit var aninyaImageLoader: ImageLoader

    override fun newImageLoader(context: PlatformContext): ImageLoader = aninyaImageLoader
}
