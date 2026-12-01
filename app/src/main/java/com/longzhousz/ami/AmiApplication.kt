package com.longzhousz.ami

import android.app.Application
import android.content.ComponentCallbacks2
import coil.EventListener
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.DataSource
import coil.memory.MemoryCache
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.longzhousz.ami.data.LibraryRepository
import com.longzhousz.ami.data.OnlineArtworkCache
import kotlinx.coroutines.launch

class AmiApplication :
    Application(),
    ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            com.longzhousz.ami.data.AppDiagnostics
                .enableDevelopmentChecks()
        }
    }

    private val repositoryHolder = lazy { LibraryRepository(this) }

    // Debug instrumentation and the optimized comparison share an isolated repository with Media3.
    @Volatile internal var assistantHarnessRepository: LibraryRepository? = null
        set(value) {
            check(BuildConfig.DEBUG || BuildConfig.ASSISTANT_HARNESS_FIXTURE)
            field = value
        }

    val repository: LibraryRepository
        get() = assistantHarnessRepository.takeIf { BuildConfig.DEBUG || BuildConfig.ASSISTANT_HARNESS_FIXTURE } ?: repositoryHolder.value

    internal val updates by lazy {
        com.longzhousz.ami.data
            .AppUpdates(this)
    }
    private var activeImageLoader: ImageLoader? = null
    internal val artwork by lazy { OnlineArtworkCache(this) }

    internal fun maintainArtworkCache() {
        artwork.cleanup(active = { repository.canMaintainCaches })
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader
            .Builder(this)
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(.12).build() }
            .diskCache(null)
            .components { add(artwork.factory()) }
            .eventListener(
                object : EventListener {
                    override fun onSuccess(
                        request: ImageRequest,
                        result: SuccessResult,
                    ) {
                        if (result.dataSource == DataSource.MEMORY_CACHE && request.data.toString().startsWith("https://")) {
                            repository.scope.launch { artwork.touch(request.data.toString()) }
                        }
                    }
                },
            ).build()
            .also {
                activeImageLoader = it
            }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) clearOptionalCaches()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        clearOptionalCaches()
    }

    private fun clearOptionalCaches() {
        if (repositoryHolder.isInitialized()) {
            repository.lyrics.trim()
            repository.trimCloud()
        }
        activeImageLoader?.memoryCache?.clear()
        artwork.clearMemory()
        com.longzhousz.ami.ui
            .clearArtworkColorCache()
    }
}
