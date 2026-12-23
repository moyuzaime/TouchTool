package org.touchtool.next

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

/** 不对外发送请求。使用本地模板、独立缓存和真实 Rust 调度线程。 */
class TaskEffectsDeviceTest {
    @get:Rule val foreground=ForegroundRenderRule()
    private val inst=InstrumentationRegistry.getInstrumentation()
    private fun value(kind:String,vararg args:String):JSONObject=TaskEffects.execute(
        inst.targetContext,kind,JSONArray(args.toList()),JSONObject(),0,0)

    @Test fun transformationsAndArchive(){
        val source="动作 / 中文😀"
        for(mode in listOf("URL","Base64")){
            val encoded=value("STRING_ENCODE",mode,source).getString("结果")
            assertEquals(source,value("STRING_DECODE",mode,encoded).getString("结果"))
        }
        assertEquals(64,value("STRING_ENCRYPT","SHA-256","abc").getString("结果").length)
        assertTrue(value("CRYPTO","摘要","abc","SHA-256").getBoolean("成功"))
        val math=TaskEffects.execute(inst.targetContext,"MATH_EXPRESSION",JSONArray(),JSONObject().put("公式","x+y*3").put("x",1).put("y",4),0,0)
        assertEquals(13,math.getInt("结果"))
        assertEquals("42",value("SCRIPT","return 6*7","3").getString("返回值"))
        val root=File(requireNotNull(TaskStore.isolated),"archive-test").also{it.mkdirs()}
        val file=File(root,"内容.txt").apply{writeText(source)}
        val dest=File(root,"result")
        val zip=File(root,"test.zip")
        assertTrue(value("ZIP_ARCHIVE","压缩",file.path,zip.path,"","标准").getBoolean("成功"))
        assertTrue(value("ZIP_ARCHIVE","解压",zip.path,dest.path,"","标准").getBoolean("成功"))
        assertEquals(source,File(dest,file.name).readText())
    }
    @Test fun twoFingerGeometry(){
        val out=JSONObject()
        val rows=TaskGestures.points("MULTI_TOUCH_GESTURE",JSONArray(listOf("双指旋转","(10,10)","(30,10)","放大","10","90","230,230")),out)
        assertEquals(4,rows.length())
        assertEquals("(20,0)",out.getString("一指终点"))
        assertEquals("(20,20)",out.getString("二指终点"))
        assertEquals(230,rows.getJSONArray(2).getInt(0))
    }

    /** 逐项核对真机任务编辑器往返，不执行带外部副作用的动作。 */
    @Test fun templateRoundTrips(){
        val id=Bridge.attach(1,0,0)
        val source=Bridge.task(3)
        try{
            requireNotNull(TaskStore.isolated)
            val types=JSONArray(Bridge.task(9,"0"))
            val seen=mutableSetOf<String>()
            repeat(types.length()){i->
                val card=types.getJSONObject(i)
                val type=card.getString("type")
                val task=JSONObject(source).put("actions",JSONArray().put(card))
                assertEquals(type,"",Bridge.task(4,task.toString()))
                assertEquals(type,JSONObject(Bridge.task(3)).getJSONArray("actions").getJSONObject(0).getString("type"))
                seen.add(type)
            }
            assertEquals(242,seen.size)
        }finally{
            Bridge.task(4,source)
            Bridge.release(id)
        }
    }

    @Test fun executeGraphAndReadBack(){
        val id=Bridge.attach(1,0,0)
        val source=Bridge.task(3)
        val original=JSONObject(source)
        val root=requireNotNull(TaskStore.isolated)
        val dest=File(root,"执行测试.txt")
        try{
            val types=JSONArray(Bridge.task(9,"0"))
            fun action(i:Int,type:String):JSONObject{
                val a=List(types.length()){types.getJSONObject(it)}.first{it.getString("type")==type}
                val result=JSONObject(a.toString()).put("id",i.toString())
                val pins=result.getJSONArray("pins")
                repeat(pins.length()){pins.getJSONObject(it).put("id","$i:$it")}
                return result
            }
            val cards=listOf(action(0,"MANUAL_START"),action(1,"WRITE_FILE"),action(2,"LOG"),action(3,"STRING_ENCODE"),action(4,"READ_FILE"))
            fun pin(card:Int,n:Int)=cards[card].getJSONArray("pins").getJSONObject(n)
            fun link(i:Int,x:Int,j:Int,y:Int){
                val from=pin(i,x)
                val to=pin(j,y)
                from.getJSONObject("links").put(to.getString("id"),j.toString())
                to.getJSONObject("links").put(from.getString("id"),i.toString())
            }
            pin(1,2).put("value",dest.path)
            pin(2,3).put("value","false")
            pin(3,0).put("index",1)
            pin(3,1).put("value","test")
            pin(4,0).put("value",dest.path)
            link(0,4,1,0);link(1,1,2,0);link(3,2,1,3);link(4,1,2,2)
            original.put("actions",JSONArray(cards)).put("flag",1).put("displayMode",1)
            assertEquals("",Bridge.task(4,original.toString()))
            SystemClock.sleep(350)
            val job=JSONObject(Bridge.task(1,"1"))
            val run=job.getLong("run")
            inst.runOnMainSync{TaskRunner.launch(foreground.activity,job)}
            val deadline=SystemClock.elapsedRealtime()+6000
            while(TaskRunner.valid(run)&&SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(30)
            assertFalse(TaskRunner.valid(run))
            val log=Bridge.task(8)
            assertTrue(log,dest.exists())
            assertEquals("dGVzdA==",dest.readText())
            assertTrue(log,log.contains("dGVzdA==")&&log.contains("_ttNormal"))
            assertTrue(TaskStore.flush())
        }finally{
            assertEquals("",Bridge.task(4,source));Bridge.release(id)
        }
    }
}