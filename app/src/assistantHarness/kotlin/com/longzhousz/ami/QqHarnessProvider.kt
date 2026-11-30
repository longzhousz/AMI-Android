package com.longzhousz.ami

import com.longzhousz.ami.core.harness.HarnessCaller
import com.longzhousz.ami.core.harness.HarnessObject
import com.longzhousz.ami.core.harness.HarnessOperation
import com.longzhousz.ami.core.harness.HarnessProvider
import com.longzhousz.ami.core.harness.HarnessResult
import com.longzhousz.ami.core.harness.MusicCandidate
import com.longzhousz.ami.core.harness.MusicOperations
import com.longzhousz.ami.core.harness.MusicSearchPage

internal fun qqHarnessProvider(): HarnessProvider {
    val id = "qq-fixture"
    return HarnessProvider(
        id,
        "QQ 音乐",
        listOf(
            HarnessOperation(MusicOperations.Search, available = { it.caller == HarnessCaller.Assistant }) { context, request ->
                val tracks =
                    listOf("合成现场甲", "合成现场乙").take(request.limit).mapIndexed { index, album ->
                        MusicCandidate(
                            HarnessObject(id, MusicOperations.TRACK_TYPE, (index + 1).toString(), context.account),
                            "同名合成曲",
                            "合成歌手",
                            album,
                            available = true,
                        )
                    }
                HarnessResult.Complete(MusicSearchPage(tracks))
            },
        ),
    )
}
