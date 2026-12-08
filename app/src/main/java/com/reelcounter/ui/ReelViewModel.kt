package com.reelcounter.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.reelcounter.R
import com.reelcounter.analytics.AppUse
import com.reelcounter.analytics.BalanceCategory
import com.reelcounter.analytics.Category
import com.reelcounter.data.UsageRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal enum class ReelNotice(val message: Int) {
    RefreshFailed(R.string.usage_refresh_failed),
    SaveFailed(R.string.usage_save_failed),
    AccessRequired(R.string.usage_access_required),
    HistoryDeleted(R.string.usage_history_deleted),
}

internal class ReelViewModel(private val repository: UsageRepository) : ViewModel() {
    val dashboard = repository.dashboard
    private val noticeChannel = Channel<ReelNotice>(Channel.BUFFERED)
    val notices = noticeChannel.receiveAsFlow()
    private val changingHistory = MutableStateFlow(false)
    val historyChangePending = changingHistory.asStateFlow()

    suspend fun refreshWhileVisible() {
        var reload = true
        var reportedFailure = false
        while (currentCoroutineContext().isActive) {
            try {
                repository.refresh(reloadApps = reload)
                if (reload) repository.reconcileCatchUp()
                reload = false
                reportedFailure = false
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                if (!reportedFailure) noticeChannel.trySend(ReelNotice.RefreshFailed)
                reportedFailure = true
            }
            delay(10_000)
        }
    }

    fun enableAnalytics(importRecent: Boolean) = changeHistory {
        repository.setAnalytics(true, importRecent)
        if (!dashboard.value.enabled) noticeChannel.trySend(ReelNotice.AccessRequired)
    }

    fun pauseAnalytics() = changeHistory { repository.setAnalytics(false) }

    fun deleteHistory() = changeHistory {
        repository.deleteHistory()
        noticeChannel.trySend(ReelNotice.HistoryDeleted)
    }

    fun setTimerSelected(id: String, selected: Boolean) = save {
        repository.edit(id) { it.copy(timer = selected) }
    }

    fun setTimerCorner(corner: Int) = save { repository.setCorner(corner) }

    fun setAppGoal(id: String, minutes: Int?) = save {
        repository.edit(id) { it.copy(goalMinutes = minutes) }
    }

    fun setAppCategory(id: String, category: Category) = save {
        repository.edit(id) { it.copy(categoryOverride = category.name) }
    }

    fun setScoringCategory(id: String, category: BalanceCategory) = save {
        repository.editScoreSettings { settings ->
            settings.copy(overrides = settings.overrides + (id to settings.rule(id).copy(category = category)))
        }
    }

    fun setAppUse(id: String, use: AppUse) = save {
        repository.editScoreSettings { settings ->
            settings.copy(overrides = settings.overrides + (id to settings.rule(id).copy(use = use)))
        }
    }

    fun setDailyBudget(minutes: Int) = save {
        repository.editScoreSettings { it.copy(budgetMinutes = minutes) }
    }

    fun setIncludeWork(enabled: Boolean) = save {
        repository.editScoreSettings { it.copy(includeWork = enabled) }
    }

    fun setGlobalPenalty(enabled: Boolean) = save {
        repository.editScoreSettings { it.copy(globalPenalty = enabled) }
    }

    private fun changeHistory(block: suspend () -> Unit) {
        if (!changingHistory.compareAndSet(expect = false, update = true)) return
        save {
            try {
                block()
            } finally {
                changingHistory.value = false
            }
        }
    }

    private fun save(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                noticeChannel.trySend(ReelNotice.SaveFailed)
            }
        }
    }

    companion object {
        fun factory(repository: UsageRepository) = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                checkNotNull(modelClass.cast(ReelViewModel(repository)))
        }
    }
}
