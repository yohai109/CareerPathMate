package com.yohai.careerpathmate.local.typeconverters

import androidx.room.TypeConverter
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.local.model.SyncOperation
import com.yohai.careerpathmate.local.model.SyncOutboxStatus

class SyncTypeConverters {
    @TypeConverter
    fun entityTypeToString(value: SyncEntityType): String = value.name

    @TypeConverter
    fun stringToEntityType(value: String): SyncEntityType = SyncEntityType.valueOf(value)

    @TypeConverter
    fun operationToString(value: SyncOperation): String = value.name

    @TypeConverter
    fun stringToOperation(value: String): SyncOperation = SyncOperation.valueOf(value)

    @TypeConverter
    fun outboxStatusToString(value: SyncOutboxStatus): String = value.name

    @TypeConverter
    fun stringToOutboxStatus(value: String): SyncOutboxStatus = SyncOutboxStatus.valueOf(value)
}
