package com.longzhousz.ami.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.longzhousz.ami.core.CloudPlaylist
import kotlin.math.floor

@Composable
internal fun Online(model: DesktopModel) {
    val user = model.cloudUser
    if (user == null) {
        SignIn(model)
        return
    }
    var query by remember(model.cloudQuery) { mutableStateOf(model.cloudQuery) }
    var albums by remember { mutableStateOf(model.cloudLists.firstOrNull()?.kind == "album") }
    val result = model.cloudPage
    val list = model.cloudCollection

    fun submit() {
        if (query.isNotBlank()) model.online(text = query.trim())
    }

    fun home(showAlbums: Boolean) {
        query = ""
        albums = showAlbums
        model.cloudHome(showAlbums)
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Search(query, { query = it.take(100) }, "在网易云搜索歌曲或艺人", Modifier.weight(1f), model, ::submit)
            Action("搜索", Icons.Rounded.Search, true, ::submit)
            Spacer(Modifier.width(6.dp))
            Label(user, Modifier.widthIn(max = 110.dp), subtle)
            Symbol(Icons.AutoMirrored.Rounded.Logout, "退出网易云账号") {
                model.dialog = Confirmation("退出网易云账号", "将清除本机登录信息和在线播放缓存，含在线歌曲的队列会停止播放。", model::logout)
            }
        }
        if (result != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Symbol(Icons.AutoMirrored.Rounded.ArrowBack, "返回收藏") { home(albums) }
                Label(list?.title ?: "搜索「${model.cloudQuery}」", Modifier.weight(1f), bold = true)
                Hint("已载入 ${result.songs.size} 首")
            }
            if (result.songs.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f).glass(), contentAlignment = Alignment.Center) {
                    Hint(if (model.cloudBusy) "正在读取…" else "没有找到可播放的歌曲。")
                }
            } else {
                key(list?.key, model.cloudQuery) { SongList(model, result.songs, Modifier.fillMaxWidth().weight(1f)) }
            }
            if (result.more && !model.cloudBusy) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Action("加载更多", Icons.Rounded.ExpandMore) { model.online(list, model.cloudQuery, more = true) }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("我的歌单", Icons.AutoMirrored.Rounded.QueueMusic, !albums) { home(false) }
                Action("收藏专辑", Icons.Rounded.Album, albums) { home(true) }
                Spacer(Modifier.weight(1f))
                Symbol(Icons.Rounded.Refresh, "刷新列表") { home(albums) }
            }
            val cards =
                remember(model.cloudLists, albums) {
                    model.cloudLists.filter { (it.kind == "album") == albums }.sortedByDescending { it.kind == "liked" }
                }
            if (cards.isEmpty()) {
                Box(Modifier.fillMaxSize().glass(), contentAlignment = Alignment.Center) {
                    Hint(
                        if (model.cloudBusy) {
                            "正在读取…"
                        } else if (albums) {
                            "还没有收藏专辑。"
                        } else {
                            "暂时没有歌单，可以尝试刷新。"
                        },
                    )
                }
            } else {
                LazyVerticalGrid(
                    GridCells.Adaptive(182.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(cards, key = { it.key }) { item ->
                        OnlineCard(item) { model.online(list = item) }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnlineCard(
    item: CloudPlaylist,
    open: () -> Unit,
) {
    val (symbol, caption) =
        when (item.kind) {
            "liked" -> Icons.Rounded.Favorite to "我喜欢"
            "album" -> Icons.Rounded.Album to item.artist.ifBlank { "专辑" }
            "created" -> Icons.AutoMirrored.Rounded.QueueMusic to "我创建的歌单"
            else -> Icons.Rounded.Bookmark to "收藏歌单"
        }
    Column(
        Modifier
            .fillMaxWidth()
            .glass()
            .clickable(onClick = open)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                symbol,
                null,
                Modifier.background(if (item.kind == "liked") accent else tile, CircleShape).padding(9.dp).size(21.dp),
                tint = if (item.kind == "liked") ink else accent,
            )
            Spacer(Modifier.weight(1f))
            Hint("${item.count} 首")
        }
        Label(item.title, bold = true)
        Label(caption, color = subtle)
    }
}

@Composable
private fun SignIn(model: DesktopModel) {
    val url = model.loginUrl
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .widthIn(max = 620.dp)
                .fillMaxWidth()
                .glass()
                .padding(28.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            when {
                url != null -> LocalQr(url, "网易云登录二维码", Modifier.size(196.dp))
                model.cloudBusy -> Box(Modifier.size(124.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else -> Icon(Icons.Rounded.CloudQueue, null, Modifier.background(tile, CircleShape).padding(24.dp).size(54.dp), tint = accent)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val title =
                    when {
                        model.scanned -> "请在手机上确认"
                        url != null -> "扫码登录"
                        model.cloudBusy -> "正在连接网易云音乐"
                        else -> "听听你的收藏"
                    }
                Text(title, fontWeight = FontWeight.Bold, fontSize = 21.sp)
                Hint(if (url == null) "登录后可在电脑上播放网易云歌单、收藏专辑与红心歌曲。登录信息由当前 Windows 用户加密保存。" else "打开手机上的网易云音乐，使用扫一扫，确认登录这台电脑。请勿把二维码发给他人。")
                if (model.cloudBusy) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Action("取消", Icons.Rounded.Close, onClick = model::cancelCloud)
                        if (url != null) Action("刷新", Icons.Rounded.Refresh, onClick = model::login)
                    }
                } else {
                    Action("扫码登录", Icons.Rounded.QrCode2, true, model::login)
                }
            }
        }
    }
}

@Composable
internal fun LocalQr(
    text: String,
    description: String,
    modifier: Modifier,
) {
    // Encode locally. Preserve the white margin and draw each module at an integer pixel size.
    val matrix = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0) }
    Canvas(modifier.background(Color.White, RoundedCornerShape(14.dp)).semantics { contentDescription = description }) {
        val unit = floor(size.minDimension / matrix.width)
        val inset = floor((size.minDimension - unit * matrix.width) / 2)
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix[x, y]) drawRect(Color.Black, Offset(inset + x * unit, inset + y * unit), Size(unit, unit))
            }
        }
    }
}
