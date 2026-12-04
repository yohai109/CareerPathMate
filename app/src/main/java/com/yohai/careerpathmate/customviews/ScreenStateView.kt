package com.yohai.careerpathmate.customviews

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.FrameLayout
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.databinding.ViewScreenStateBinding

/**
 * A theme-aware, full-size placeholder for loading, empty and error screen states.
 *
 * The content is scrollable and centred, uses scaled sp text sizes, follows the current
 * layout direction and takes its colours from the active (light or dark) theme.
 */
class ScreenStateView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : FrameLayout(context, attrs, defStyle) {

    private val binding = ViewScreenStateBinding.inflate(
        LayoutInflater.from(context),
        this,
        true
    )

    fun showLoading(@StringRes titleRes: Int, @StringRes messageRes: Int) {
        render(
            iconRes = null,
            titleRes = titleRes,
            messageRes = messageRes,
            actionLabelRes = null,
            showProgress = true,
            action = null
        )
    }

    fun showMessage(
        @DrawableRes iconRes: Int,
        @StringRes titleRes: Int,
        @StringRes messageRes: Int,
        @StringRes actionLabelRes: Int,
        action: () -> Unit
    ) {
        render(
            iconRes = iconRes,
            titleRes = titleRes,
            messageRes = messageRes,
            actionLabelRes = actionLabelRes,
            showProgress = false,
            action = action
        )
    }

    fun showError(
        @StringRes titleRes: Int,
        @StringRes messageRes: Int,
        @StringRes actionLabelRes: Int,
        action: () -> Unit
    ) {
        showMessage(
            iconRes = R.drawable.ic_red_x,
            titleRes = titleRes,
            messageRes = messageRes,
            actionLabelRes = actionLabelRes,
            action = action
        )
    }

    fun hide() {
        isVisible = false
    }

    private fun render(
        @DrawableRes iconRes: Int?,
        @StringRes titleRes: Int,
        @StringRes messageRes: Int,
        @StringRes actionLabelRes: Int?,
        showProgress: Boolean,
        action: (() -> Unit)?
    ) {
        isVisible = true
        binding.apply {
            stateProgress.isVisible = showProgress
            stateProgress.contentDescription =
                if (showProgress) context.getString(titleRes) else null

            stateIcon.isVisible = iconRes != null
            iconRes?.let(stateIcon::setImageResource)

            stateTitle.setText(titleRes)
            stateMessage.setText(messageRes)

            val hasAction = action != null && actionLabelRes != null
            stateAction.isVisible = hasAction
            if (hasAction) {
                stateAction.setText(actionLabelRes!!)
                stateAction.setOnClickListener { action?.invoke() }
            } else {
                stateAction.setOnClickListener(null)
            }
        }
    }
}
