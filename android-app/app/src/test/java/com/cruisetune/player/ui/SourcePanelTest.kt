package com.cruisetune.player.ui

import android.content.ComponentName
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import com.cruisetune.player.CruiseApplication
import com.cruisetune.player.core.*
import com.cruisetune.player.data.LibraryState
import com.cruisetune.player.playback.PlaybackService
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,33],application=CruiseApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@androidx.media3.common.util.UnstableApi
class SourcePanelTest {
    private val app get()=RuntimeEnvironment.getApplication() as CruiseApplication
    private val latest get()=ShadowDialog.getLatestDialog() as AlertDialog
    private val main get()=shadowOf(Looper.getMainLooper())

    @Before fun prepare() {
        org.robolectric.nativeruntime.DefaultNativeRuntimeLoader.injectAndLoad()
        shadowOf(app).declareComponentUnbindable(ComponentName(app,PlaybackService::class.java))
        RuntimeEnvironment.setQualifiers("zh-rCN-w640dp-h360dp-land-mdpi")
        RuntimeEnvironment.setFontScale(1.6f)
    }

    private fun buttons(dialog:AlertDialog)=views(dialog.window!!.decorView).filterIsInstance<TouchButton>()
    private fun open(activity:MainActivity) {
        views(activity.window.decorView).filterIsInstance<TouchButton>().single { it.text=="来源" }.performClick()
        main.idle()
    }

    private fun await(condition:()->Boolean) {
        val deadline=System.nanoTime()+5_000_000_000
        while(!condition() && System.nanoTime()<deadline) {
            main.idleFor(Duration.ofMillis(20))
            Thread.sleep(5)
        }
        assertTrue(condition())
    }

    @Test fun storageShowsUsageAndClearsOnlyStreamingBytesAfterConfirmation() {
        shadowOf(app).grantPermissions(app.packageName+".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        org.robolectric.shadows.ShadowStatFs.registerStats(app.filesDir.absolutePath,2000000,1500000,1500000)
        val media=app.media
        fun seed(cache:Cache) {
            val source=CacheDataSource.Factory().setCache(cache)
                .setUpstreamDataSourceFactory { ByteArrayDataSource(ByteArray(1024)) }.createDataSource()
            CacheWriter(source,DataSpec.Builder().setUri("cruisetune://track/fixture").setKey("fixture").build(),null,null).cache()
        }
        seed(media.stream)
        seed(media.offline)
        val owner=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try {
            views(owner.get().window.decorView).filterIsInstance<TouchButton>().single { it.text=="设置" }.performClick()
            val settings=latest
            buttons(settings).single { it.text=="缓存与离线" }.performClick()
            val clear=buttons(settings).single { it.text=="清理流式缓存" }
            await { clear.isEnabled }
            assertTrue(views(settings.window!!.decorView).filterIsInstance<TextView>().any {
                it.text.contains("流式缓存") && it.text.contains("离线下载") && it.text.contains("/")
            })
            assertFalse(buttons(settings).single { it.text=="保留当前歌曲离线" }.isShown)
            clear.performClick()
            assertTrue(latest.findViewById<TextView>(android.R.id.message)!!.text.contains("预计释放"))
            latest.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            main.idle()
            assertEquals(1024L,media.stream.cacheSpace)
            clear.performClick()
            latest.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            await { media.stream.cacheSpace==0L && !clear.isEnabled }
            assertEquals(1024L,media.offline.cacheSpace)
        } finally {
            owner.pause().stop().destroy()
            media.stream.release()
            media.offline.release()
        }
    }

    @Test fun removalIdentifiesTheExactFolderAndCancelPreservesItsParent() {
        val owner=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try {
            val sources=(1..6).map { MusicSource("s$it",SourceKind.QUARK,"收藏","root$it","test-account") }
            val paths=sources.associate { it.id to org.json.JSONArray(listOf("专辑 ${it.id}","收藏")).toString() }
            val state=LibraryState(sources,listOf(Track("song","s2","file","Demo")),sourcePaths=paths)
            ReflectionHelpers.setField(owner.get(),"library",state)
            open(owner.get())
            val parent=latest
            val root=parent.window!!.decorView
            measureExactly(root,608,336)
            val items=buttons(parent)
            assertEquals(6,items.filter { it.text.startsWith("目录 ") }.map { it.text }.distinct().size)
            assertTrue(items.any { it.text.contains("专辑 s2 / 收藏") && it.text.contains("1 首") })
            val scroll=views(root).filterIsInstance<ScrollView>().single { it.isShown && it.canScrollVertically(1) }
            scroll.scrollTo(0,110)
            val position=scroll.scrollY
            assertTrue(position>0)
            items.single { it.contentDescription=="管理：目录 2 · 收藏" }.performClick()
            val management=latest
            buttons(management).single { it.text=="移除音乐目录" }.performClick()
            val confirm=latest
            val message=confirm.findViewById<TextView>(android.R.id.message)!!.text
            assertTrue(message.contains("专辑 s2 / 收藏") && message.contains("1 首"))
            assertFalse(message.contains("test-account"))
            confirm.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            main.idle()
            assertTrue(management.isShowing)
            buttons(management).single { it.text=="返回" }.performClick()
            main.idle()
            assertTrue(parent.isShowing)
            assertEquals(position,scroll.scrollY)
            items.single { it.text=="账号管理" }.performClick()
            latest.onBackPressedDispatcher.onBackPressed()
            main.idle()
            assertTrue(parent.isShowing)
            assertEquals(position,scroll.scrollY)
        } finally { owner.pause().stop().destroy() }
    }

    @Test fun pickerKeepsActionsOutsideLongListsAndCancelLeavesTheLibraryUntouched() {
        val owner=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        val factory:(SourceKind,String)->MusicProvider={_,_->object:MusicProvider {
            override suspend fun listChildren(parentId:String)=List(12) { RemoteEntry("album$it","专辑 $it",true,0,"") }
            override suspend fun resolve(fileId:String):ReadRequest=error("Unexpected playback")
        }}
        try {
            ReflectionHelpers.setField(app.library,"providerFactory",factory)
            app.preferences.edit().putString("quarkAccount","synthetic").commit()
            open(owner.get())
            val parent=latest
            buttons(parent).single { it.text=="添加音乐目录" }.performClick()
            val add=latest
            buttons(add).single { it.text=="夸克网盘目录" }.performClick()
            val picker=latest
            val choose=buttons(picker).single { it.text=="使用当前目录" }
            await { choose.isEnabled }
            val decor=picker.window!!.decorView as ViewGroup
            measureExactly(decor,608,336)
            val list=views(decor).filterIsInstance<ScrollView>().single { it.isShown && it.canScrollVertically(1) }
            fun bounds():Rect {
                val rect=Rect(0,0,choose.width,choose.height)
                decor.offsetDescendantRectToMyCoords(choose,rect)
                return rect
            }
            val before=bounds()
            assertTrue(before.height()>=48 && before.bottom<=336 && before.top>=0)
            list.scrollTo(0,700)
            assertTrue(list.scrollY>0)
            assertEquals(before,bounds())
            buttons(picker).single { it.text=="取消" }.performClick()
            main.idle()
            assertTrue(app.database.sources().isEmpty())
            assertTrue(add.isShowing && parent.isShowing)
            buttons(add).single { it.text=="夸克网盘目录" }.performClick()
            val reopened=latest
            val use=buttons(reopened).single { it.text=="使用当前目录" }
            await { use.isEnabled }
            buttons(reopened).first { it.text.startsWith("专辑 ") }.performClick()
            await { use.isEnabled }
            views(reopened.window!!.decorView).filterIsInstance<CalmSwitch>().single().isChecked=false
            use.performClick()
            await { app.library.state.value.sources.size==1 && app.library.state.value.scanning==null }
            val saved=app.library.state.value.sources.single()
            assertEquals("album0",saved.rootId)
            assertEquals("专辑 0",app.library.state.value.sourcePresentations().single().path)
            assertFalse(saved.recursive)
            assertFalse(parent.isShowing || add.isShowing || reopened.isShowing)
        } finally {
            ReflectionHelpers.setField(app.library,"providerFactory",null)
            app.preferences.edit().remove("quarkAccount").commit()
            owner.pause().stop().destroy()
        }
    }

    @Test fun existingDirectoryOnlyListsChildrenOnRequestAndBackRestoresItsOptions() {
        val owner = Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        val account = "synthetic"
        val root = MusicSource("existing", SourceKind.QUARK, "音乐", "0", account, recursive = false)
        val lookups = mutableListOf<String>()
        val factory: (SourceKind, String) -> MusicProvider = { _, _ ->
            object : MusicProvider {
                override suspend fun listChildren(parentId: String): List<RemoteEntry> {
                    lookups.add(parentId)
                    return listOf(RemoteEntry("child", "专辑", true, 0, ""))
                }
                override suspend fun resolve(fileId: String): ReadRequest = error("Unexpected playback")
            }
        }
        try {
            app.database.saveSource(root)
            app.preferences.edit().putString("quarkAccount", account).commit()
            ReflectionHelpers.setField(app.library, "providerFactory", factory)
            owner.get().showQuarkFolders()
            val picker = latest
            val use = buttons(picker).single { it.text == "使用当前目录" }
            await { use.isEnabled }
            assertTrue(lookups.isEmpty())
            buttons(picker).single { it.text == "继续浏览子目录" }.performClick()
            await { use.isEnabled }
            buttons(picker).single { it.text.startsWith("专辑 ") }.performClick()
            await { use.isEnabled }
            picker.onBackPressedDispatcher.onBackPressed()
            await { use.isEnabled }
            assertEquals(listOf("0", "child"), lookups)
            assertFalse(views(picker.window!!.decorView).filterIsInstance<CalmSwitch>().single().isChecked)
            assertTrue(buttons(picker).any { it.text == "继续浏览子目录" })
            picker.dismiss()
            assertEquals(listOf(root), app.database.sources())
        } finally {
            ReflectionHelpers.setField(app.library, "providerFactory", null)
            app.preferences.edit().remove("quarkAccount").commit()
            owner.pause().stop().destroy()
        }
    }

    @Test fun qrFrameUsesTheAvailableSquareAtLargeFontSizes() {
        val owner=Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            for((width,height) in listOf(600 to 304,600 to 168,960 to 480,335 to 601)) {
                RuntimeEnvironment.setQualifiers("zh-rCN-w${width}dp-h${height}dp-${if(width>height)"land" else "port"}-mdpi")
                RuntimeEnvironment.setFontScale(1.6f)
                val login=QrLoginLayout(app)
                login.configure("二维码","用手机夸克扫码",listOf("刷新" to {},"授权码" to {},"打开授权页" to {}))
                measureExactly(login,width,height)
                val qr=login.qr
                assertEquals(qr.width,qr.height)
                assertTrue(qr.width>=144)
                assertTrue(qr.left>=0 && qr.top>=0 && qr.bottom<=login.frame.height && qr.right<=login.frame.width)
            }
        } finally { owner.destroy() }
    }
}
