package com.chenzixin.wrongbook.di

import com.chenzixin.wrongbook.data.ocr.OcrEngine
import com.chenzixin.wrongbook.data.remote.LlmClient
import com.chenzixin.wrongbook.data.remote.OpenAiCompatLlmClient
import com.chenzixin.wrongbook.data.repository.ChatRepository
import com.chenzixin.wrongbook.data.repository.ChatRepositoryImpl
import com.chenzixin.wrongbook.data.repository.QuestionRepository
import com.chenzixin.wrongbook.data.repository.QuestionRepositoryImpl
import com.chenzixin.wrongbook.data.repository.SettingsRepository
import com.chenzixin.wrongbook.data.repository.SettingsRepositoryImpl
import com.chenzixin.wrongbook.data.repository.TagRepository
import com.chenzixin.wrongbook.data.repository.TagRepositoryImpl
import dagger.Binds
import dagger.Provides
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindQuestionRepository(impl: QuestionRepositoryImpl): QuestionRepository

    @Binds
    @Singleton
    abstract fun bindTagRepository(impl: TagRepositoryImpl): TagRepository

    @Binds
    @Singleton
    abstract fun bindSettingsRepository(impl: SettingsRepositoryImpl): SettingsRepository

    @Binds
    @Singleton
    abstract fun bindChatRepository(impl: ChatRepositoryImpl): ChatRepository

    @Binds
    @Singleton
    abstract fun bindLlmClient(impl: OpenAiCompatLlmClient): LlmClient

    companion object {
        // OCR 引擎按设置路由（ML Kit / PaddleOCR），所以这里用 Provides 而不是 Binds
        @Provides
        @Singleton
        fun provideOcrEngine(impl: com.chenzixin.wrongbook.data.ocr.RoutingOcrEngine): OcrEngine = impl
    }
}
