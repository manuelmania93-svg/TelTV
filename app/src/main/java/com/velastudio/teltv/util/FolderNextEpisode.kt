package com.velastudio.teltv.util

import com.velastudio.teltv.data.local.VideoIndexDao
import com.velastudio.teltv.data.local.VideoIndexEntity

/** Next in the Telegram channel or forum topic, in oldest-to-newest post order. */
internal suspend fun findNextFolderEpisode(
    current: VideoIndexEntity,
    dao: VideoIndexDao,
    refreshNewest: suspend (Long) -> Unit,
): VideoIndexEntity? {
    dao.getNextInChannel(current.chatId, current.messageId)?.let { return it }
    // The next video would be newer than the cached end, so refresh the head rather
    // than paging farther into older posts. A forum topic's virtual ID stays scoped.
    refreshNewest(current.chatId)
    return dao.getNextInChannel(current.chatId, current.messageId)
}
