package com.yohai.careerpathmate.local.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.yohai.careerpathmate.local.workspace.Workspace
import com.yohai.careerpathmate.uimodels.JobLocationUi
import com.yohai.careerpathmate.uimodels.JobUiModel
import com.yohai.careerpathmate.uimodels.JobUiStatus
import java.util.UUID

@Entity(
    tableName = "jobs",
    indices = [Index("workspaceId")]
)
data class JobEntity @JvmOverloads constructor(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val companyName: String,
    val contactName: String,
    val description: String,
    val status: JobStatus = JobStatus.OnGoing,
    val location: JobLocation = JobLocation.Hybrid,
    @ColumnInfo(defaultValue = "'guest'")
    val workspaceId: String = Workspace.GUEST_ID
) {
    constructor(
        jobUiModel: JobUiModel,
        workspaceId: String = Workspace.GUEST_ID
    ) : this(
        id = jobUiModel.id,
        companyName = jobUiModel.companyName,
        contactName = jobUiModel.contactName,
        description = jobUiModel.description,
        status = JobStatus.fromJobUiStatus(jobUiModel.status),
        location = JobLocation.fromJobLocationUi(jobUiModel.location),
        workspaceId = workspaceId
    )
}

enum class JobLocation {
    OnSite,
    Remote,
    Hybrid;

    companion object {
        fun fromJobLocationUi(location: JobLocationUi) = when (location) {
            JobLocationUi.OnSite -> OnSite
            JobLocationUi.Remote -> Remote
            JobLocationUi.Hybrid -> Hybrid
        }
    }
}

enum class JobStatus {
    OnGoing,
    Old,
    Yes,
    No;

    companion object {
        fun fromJobUiStatus(status: JobUiStatus) = when (status) {
            JobUiStatus.OnGoing -> OnGoing
            JobUiStatus.Old -> Old
            JobUiStatus.Yes -> Yes
            JobUiStatus.No -> No
        }
    }
}