package com.whale.ime.storage.dao

import androidx.room.Dao
import androidx.room.Query
import com.whale.ime.storage.BaseDao
import com.whale.ime.storage.entity.StagedWord

@Dao
interface StagedWordDao : BaseDao<StagedWord> {

    @Query("select * from staged_word where word = :word")
    fun find(word: String): StagedWord?

    @Query("select * from staged_word order by lastSeenAt desc, hits desc, word asc")
    fun getAll(): List<StagedWord>

    @Query("select count(*) from staged_word")
    fun count(): Int

    @Query(
        """
        select * from staged_word
        where :keyword = '' or word like '%' || :keyword || '%' or code like '%' || :keyword || '%'
        order by hits desc, lastSeenAt desc, word asc
        limit :limit offset :offset
        """
    )
    fun page(keyword: String, limit: Int, offset: Int): List<StagedWord>

    @Query(
        """
        select count(*) from staged_word
        where :keyword = '' or word like '%' || :keyword || '%' or code like '%' || :keyword || '%'
        """
    )
    fun countQuery(keyword: String): Int

    @Query("select * from staged_word order by hits asc, lastSeenAt asc limit :limit")
    fun weakest(limit: Int): List<StagedWord>

    @Query("delete from staged_word where word = :word")
    fun deleteByWord(word: String): Int

    @Query("delete from staged_word where lastSeenAt < :cutoff")
    fun deleteExpired(cutoff: Long): Int

    @Query("delete from staged_word")
    fun deleteAll()
}
