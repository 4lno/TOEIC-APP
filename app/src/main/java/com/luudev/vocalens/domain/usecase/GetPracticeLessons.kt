package com.luudev.vocalens.domain.usecase

import com.luudev.vocalens.domain.repository.PracticeRepository
import com.luudev.vocalens.domain.repository.PracticeCatalogRepository

class GetPracticeLessons(private val repository: PracticeRepository) {
    operator fun invoke(userId: String) = repository.observeLessons(userId)
}

class RefreshPracticeCatalog(private val repository: PracticeCatalogRepository) {
    suspend operator fun invoke() = repository.refresh()
}
