package me.mudkip.moememos.data.local.entity

import androidx.room3.Embedded
import androidx.room3.Relation

data class MemoWithResources(
    @Embedded val memo: MemoEntity,
    @Relation(
        parentColumns = ["identifier"],
        entityColumns = ["memoId"]
    )
    val resources: List<ResourceEntity>
)
