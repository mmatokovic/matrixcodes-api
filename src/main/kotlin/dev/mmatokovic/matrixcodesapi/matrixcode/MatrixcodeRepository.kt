package dev.mmatokovic.matrixcodesapi.matrixcode

import kotlinx.coroutines.flow.Flow
import org.springframework.data.r2dbc.repository.Modifying
import org.springframework.data.r2dbc.repository.Query
import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import java.util.UUID

interface MatrixcodeRepository : CoroutineCrudRepository<Matrixcode, UUID> {
    @Modifying
    @Query("DELETE FROM matrixcode WHERE id = :id")
    suspend fun deleteExisting(id: UUID): Int

    @Query("SELECT * FROM matrixcode ORDER BY modified_at DESC NULLS LAST, id LIMIT :limit OFFSET :offset")
    fun listPage(
        limit: Int,
        offset: Long,
    ): Flow<Matrixcode>
}
