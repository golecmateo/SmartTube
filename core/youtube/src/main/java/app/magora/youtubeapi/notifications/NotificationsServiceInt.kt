package app.magora.youtubeapi.notifications

import app.magora.mediaserviceinterfaces.data.MediaGroup
import app.magora.mediaserviceinterfaces.data.MediaItem
import app.magora.mediaserviceinterfaces.data.NotificationState
import app.magora.youtubeapi.actions.ActionsServiceWrapper
import app.magora.youtubeapi.common.models.impl.mediagroup.NotificationsMediaGroup
import app.magora.googlecommon.common.helpers.RetrofitHelper
import app.magora.youtubeapi.common.models.impl.NotificationStateImpl
import app.magora.youtubeapi.common.models.impl.mediaitem.NotificationMediaItem

internal open class NotificationsServiceInt {
    private val mService: NotificationsApi = RetrofitHelper.create(NotificationsApi::class.java)

    open fun getItems(): MediaGroup? {
        val result = mService.getNotifications(NotificationsApiHelper.getNotificationsQuery())

        return RetrofitHelper.getWithErrors(result)?.let { NotificationsMediaGroup(it) }
    }

    open fun hideNotification(item: MediaItem?) {
        if (item is NotificationMediaItem) {
            hideNotification(item.hideNotificationToken)
        }
    }

    open fun modifyNotification(notificationState: NotificationState?) {
        if (notificationState is NotificationStateImpl) {
            notificationState.setSelected()

            //if (!notificationState.isSubscribed) {
            //    ActionsService.instance().subscribe(notificationState.channelId, notificationState.params)
            //}

            // Fix bug when notification cannot be modified
            ActionsServiceWrapper.instance().subscribe(notificationState.channelId, notificationState.params)

            modifyNotification(notificationState.stateParams)
        }
    }

    private fun hideNotification(hideNotificationToken: String?) {
        if (hideNotificationToken == null) {
            return
        }

        val result = mService.getHideNotification(NotificationsApiHelper.getHideNotificationQuery(hideNotificationToken))

        RetrofitHelper.get(result)
    }

    private fun modifyNotification(modifyNotificationParams: String?) {
        if (modifyNotificationParams == null) {
            return
        }

        val result = mService.getModifyNotification(NotificationsApiHelper.getModifyNotificationQuery(modifyNotificationParams))

        RetrofitHelper.getWithErrors(result)
    }
}