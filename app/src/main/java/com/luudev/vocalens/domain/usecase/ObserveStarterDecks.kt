package com.luudev.vocalens.domain.usecase

import com.luudev.vocalens.domain.repository.StarterDeckRepository

class ObserveStarterDecks(private val repository: StarterDeckRepository) {
    operator fun invoke() = repository.observePublished()
}
