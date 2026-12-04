package uk.gov.defra.mmocatchrecord.core.di

import javax.inject.Qualifier

/** Qualifies the `Dispatchers.IO` [kotlinx.coroutines.CoroutineDispatcher] for blocking file work. */
@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class IoDispatcher
