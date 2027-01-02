package app.magora.youtubeapi.notifications.gen

import app.magora.youtubeapi.common.models.gen.getNotificationToken
import app.magora.youtubeapi.common.models.gen.getText

internal fun NotificationsResult.getItems(): List<NotificationItem?>? =
    actions?.firstOrNull()?.openPopupAction?.popup?.multiPageMenuRenderer?.sections?.firstOrNull()?.multiPageMenuNotificationSectionRenderer?.items

internal fun NotificationItem.getVideoId() = notificationRenderer?.navigationEndpoint?.watchEndpoint?.videoId
internal fun NotificationItem.getThumbnails() = notificationRenderer?.videoThumbnail
internal fun NotificationItem.getMessage() = notificationRenderer?.shortMessage?.getText()
internal fun NotificationItem.getPublishedTime() = notificationRenderer?.sentTimeText?.getText()
internal fun NotificationItem.getNotificationToken() = notificationRenderer?.contextualMenu?.getNotificationToken()
internal fun NotificationItem.getTitle() = getMessage()?.split(":", limit = 2)?.getOrNull(1)?.trim() ?: getMessage()
internal fun NotificationItem.getUserName() = getMessage()?.split(":", limit = 2)?.getOrNull(0)