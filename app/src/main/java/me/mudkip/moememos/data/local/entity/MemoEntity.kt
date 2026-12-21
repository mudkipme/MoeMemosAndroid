package me.mudkip.moememos.data.local.entity

import androidx.room3.Entity
import androidx.room3.Embedded
import androidx.room3.Ignore
import androidx.room3.Index
import androidx.room3.PrimaryKey
import me.mudkip.moememos.data.model.MemoRepresentable
import me.mudkip.moememos.data.model.MemoLocation
import me.mudkip.moememos.data.model.MemoVisibility
import java.time.Instant

@Entity(
    tableName = "memos",
    indices = [
        Index(value = ["accountKey"]),
        Index(value = ["accountKey", "remoteId"])
    ]
)
data class MemoEntity(
    @PrimaryKey
    val identifier: String,
    override val remoteId: String? = null,
    val accountKey: String,
    override val content: String,
    override val date: Instant,
    override val visibility: MemoVisibility,
    override val pinned: Boolean,
    override val archived: Boolean = false,
    val needsSync: Boolean = true,
    val isDeleted: Boolean = false,
    val lastModified: Instant = Instant.now(),
    val lastSyncedAt: Instant? = null,
    @Embedded(prefix = "location_")
    override val location: MemoLocation? = null,
) : MemoRepresentable {
    @Ignore
    override var resources: List<ResourceEntity> = emptyList()
}
