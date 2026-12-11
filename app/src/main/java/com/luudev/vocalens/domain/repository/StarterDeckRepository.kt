package com.luudev.vocalens.domain.repository

import com.luudev.vocalens.domain.model.StarterDeck
import kotlinx.coroutines.flow.Flow

interface StarterDeckRepository {
    fun observePublished(): Flow<List<StarterDeck>>
}
