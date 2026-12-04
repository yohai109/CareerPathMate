package com.yohai.careerpathmate.auth

import android.app.Application
import com.yohai.careerpathmate.BuildConfig
import com.yohai.careerpathmate.sync.SyncSessionProvider
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AuthModule {

    @Binds
    @Singleton
    abstract fun bindAuthService(repository: AuthRepository): AuthService

    @Binds
    @Singleton
    abstract fun bindSyncSessionProvider(
        provider: AuthSyncSessionProvider
    ): SyncSessionProvider

    companion object {
        @Provides
        @Singleton
        fun provideAuthConfig(): AuthConfig = AuthConfig(
            baseUrl = BuildConfig.SUPABASE_URL,
            anonKey = BuildConfig.SUPABASE_ANON_KEY,
            redirectScheme = BuildConfig.AUTH_REDIRECT_SCHEME
        )

        @Provides
        @Singleton
        fun provideAuthSessionStore(application: Application): AuthSessionStore =
            EncryptedAuthSessionStore(application)

        @Provides
        @Singleton
        fun provideAuthApi(config: AuthConfig): AuthApi = SupabaseAuthApi(config)
    }
}
