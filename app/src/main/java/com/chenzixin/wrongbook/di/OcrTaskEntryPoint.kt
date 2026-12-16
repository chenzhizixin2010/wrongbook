package com.chenzixin.wrongbook.di

import com.chenzixin.wrongbook.data.ocr.OcrTaskRunner
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** 让 WorkManager 的 Worker（非 Hilt 管理的对象）拿到 OcrTaskRunner。 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface OcrTaskEntryPoint {
    fun ocrTaskRunner(): OcrTaskRunner
}
