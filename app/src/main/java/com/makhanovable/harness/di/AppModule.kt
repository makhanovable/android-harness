package com.makhanovable.harness.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.makhanovable.harness.data.device.AccessibilityScreenController
import com.makhanovable.harness.data.device.AndroidPermissionChecker
import com.makhanovable.harness.data.device.AndroidSpeechListener
import com.makhanovable.harness.data.device.TtsSpeaker
import com.makhanovable.harness.data.device.VoiceUserConfirmer
import com.makhanovable.harness.data.llm.RoutingAgentBrain
import com.makhanovable.harness.data.local.AppDatabase
import com.makhanovable.harness.data.local.CommandDao
import com.makhanovable.harness.data.local.CommandRepositoryImpl
import com.makhanovable.harness.data.local.RouteDao
import com.makhanovable.harness.data.local.RouteMemoryImpl
import com.makhanovable.harness.data.settings.SettingsRepositoryImpl
import com.makhanovable.harness.domain.device.PermissionChecker
import com.makhanovable.harness.domain.device.ScreenController
import com.makhanovable.harness.domain.device.Speaker
import com.makhanovable.harness.domain.device.SpeechListener
import com.makhanovable.harness.domain.device.UserConfirmer
import com.makhanovable.harness.domain.device.VoiceListeningController
import com.makhanovable.harness.domain.repository.AgentBrain
import com.makhanovable.harness.domain.repository.CommandRepository
import com.makhanovable.harness.domain.repository.RouteMemory
import com.makhanovable.harness.domain.repository.SettingsRepository
import com.makhanovable.harness.service.VoiceListeningControllerImpl
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    @ApplicationScope
    fun provideApplicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    @Singleton
    fun provideJson(): Json = Json { ignoreUnknownKeys = true }

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "harness.db")
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .build()

    @Provides
    fun provideCommandDao(database: AppDatabase): CommandDao = database.commandDao()

    @Provides
    fun provideRouteDao(database: AppDatabase): RouteDao = database.routeDao()

    @Provides
    @Singleton
    fun provideDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("settings") }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds abstract fun agentTracer(impl: com.makhanovable.harness.data.device.CompositeAgentTracer): com.makhanovable.harness.domain.device.AgentTracer
    @Binds abstract fun commandRepository(impl: CommandRepositoryImpl): CommandRepository
    @Binds abstract fun routeMemory(impl: RouteMemoryImpl): RouteMemory
    @Binds abstract fun settingsRepository(impl: SettingsRepositoryImpl): SettingsRepository
    @Binds abstract fun agentBrain(impl: RoutingAgentBrain): AgentBrain
    @Binds abstract fun screenController(impl: AccessibilityScreenController): ScreenController
    @Binds abstract fun speechListener(impl: AndroidSpeechListener): SpeechListener
    @Binds abstract fun speaker(impl: TtsSpeaker): Speaker
    @Binds abstract fun userConfirmer(impl: VoiceUserConfirmer): UserConfirmer
    @Binds abstract fun permissionChecker(impl: AndroidPermissionChecker): PermissionChecker
    @Binds abstract fun voiceListeningController(impl: VoiceListeningControllerImpl): VoiceListeningController
}
