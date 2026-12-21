package me.mudkip.moememos.data.local.entity

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import me.mudkip.moememos.data.model.ResourceRepresentable
import java.time.Instant

@Entity(
    tableName = "resources",
    indices = [
        Index(value = ["memoId"]),
        Index(value = ["accountKey"]),
        Index(value = ["accountKey", "remoteId"])
    ],
    foreignKeys = [
        ForeignKey(
            entity = MemoEntity::class,
            parentColumns = ["identifier"],
            childColumns = ["memoId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class ResourceEntity(
    @PrimaryKey
    val identifier: String,
    override val remoteId: String? = null,
    val accountKey: String,
    override val date: Instant,
    override val filename: String,
    override val uri: String,
    override val localUri: String? = null,
    override val mimeType: String?,
    val memoId: String? = null
) : ResourceRepresentable
