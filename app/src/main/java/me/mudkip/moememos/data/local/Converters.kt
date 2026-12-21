package me.mudkip.moememos.data.local

import androidx.room3.ColumnTypeConverter
import me.mudkip.moememos.data.model.MemoVisibility
import java.time.Instant

class Converters {
    @ColumnTypeConverter
    fun fromTimestamp(value: Long?): Instant? {
        return value?.let { Instant.ofEpochMilli(it) }
    }

    @ColumnTypeConverter
    fun dateToTimestamp(date: Instant?): Long? {
        return date?.toEpochMilli()
    }

    @ColumnTypeConverter
    fun toMemoVisibility(value: String) = enumValueOf<MemoVisibility>(value)

    @ColumnTypeConverter
    fun fromMemoVisibility(value: MemoVisibility) = value.name
}