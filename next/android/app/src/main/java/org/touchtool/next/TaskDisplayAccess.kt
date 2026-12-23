package org.touchtool.next

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.*
import org.json.JSONArray
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

/** 仅在管理页主动读取屏幕时使用已经授权的 Shizuku 服务，不主动申请权限。 */
internal object TaskDisplayAccess {
    private val main=Handler(Looper.getMainLooper())
    private val io=Executors.newSingleThreadExecutor()
    private var binding=false
    private var bound:ITaskDisplays?=null
    private val waiting=mutableListOf<(ITaskDisplays?)->Unit>()
    private fun authorized()=TaskStore.isolated==null&&Build.VERSION.SDK_INT>=30&&runCatching {
        Shizuku.pingBinder()&&Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)
    private fun complete(service:ITaskDisplays?){
        binding=false
        bound=service
        waiting.toList().also{waiting.clear()}.forEach{it(service)}
    }
    private val timeout=Runnable{complete(null)}
    private val connection=object:ServiceConnection{
        override fun onServiceConnected(name:ComponentName,binder:IBinder){
            main.post{
                main.removeCallbacks(timeout)
                complete(if(authorized())ITaskDisplays.Stub.asInterface(binder) else null)
            }
        }
        override fun onServiceDisconnected(name:ComponentName){
            main.post{main.removeCallbacks(timeout);complete(null)}
        }
    }
    fun service(c:Context,ready:(ITaskDisplays?)->Unit){
        if(!authorized()){ready(null);return}
        val active=bound
        if(active!=null&&active.asBinder().isBinderAlive){ready(active);return}
        waiting.add(ready)
        if(binding)return
        binding=true
        val args=Shizuku.UserServiceArgs(ComponentName(c.packageName,TaskDisplayService::class.java.name))
            .processNameSuffix("task_displays").version(1).daemon(false)
        main.postDelayed(timeout,2500L)
        runCatching{Shizuku.bindUserService(args,connection)}.onFailure{main.removeCallbacks(timeout);complete(null)}
    }
    fun windows(service:ITaskDisplays,ids:IntArray,ready:(List<TaskDisplayWindows.Window>?)->Unit){
        io.execute{
            val rows=runCatching{
                check(authorized())
                val list=JSONArray(service.windows(ids))
                List(list.length()){i->
                    val row=list.getJSONArray(i)
                    TaskDisplayWindows.Window(row.getInt(0),row.getInt(1),row.getString(2),row.getBoolean(3),row.optBoolean(4))
                }
            }.getOrNull()
            main.post{ready(rows)}
        }
    }
    fun move(service:ITaskDisplays,w:TaskDisplayWindows.Window,target:Int,done:(Boolean)->Unit){
        io.execute{
            val ok=runCatching{authorized()&&service.move(w.task,w.pkg,w.display,target)}.getOrDefault(false)
            main.post{done(ok)}
        }
    }
}

/** Shizuku 的非驻留用户服务。只返回独立窗口的四项摘要，移动前重新校验原任务。 */
class TaskDisplayService(private val host:Context):ITaskDisplays.Stub(){
    private fun verify(){
        check(Binder.getCallingUid()==host.applicationInfo.uid){"调用方不匹配"}
    }
    private fun read(allowed:Set<Int>):List<TaskDisplayWindows.Window>{
        val child=ProcessBuilder("/system/bin/dumpsys","-t","3","activity","activities").redirectErrorStream(true).start()
        try{
            val list=child.inputStream.bufferedReader().useLines{lines->
                TaskDisplayWindows.parse(lines,host.applicationInfo.uid/100000,host.packageName,allowed)
            }
            check(child.waitFor()==0)
            return list
        }finally{child.destroy()}
    }
    override fun windows(displays:IntArray):String{
        verify()
        require(displays.size in 1..4&&displays.all{it>=0})
        val result=JSONArray()
        for(w in read(displays.toSet()))result.put(JSONArray().put(w.display).put(w.task).put(w.pkg).put(w.top).put(w.freeform))
        return result.toString()
    }
    override fun move(task:Int,pkg:String,fromDisplay:Int,toDisplay:Int):Boolean{
        verify()
        if(task<=0||fromDisplay<0||toDisplay<0||fromDisplay==toDisplay||pkg==host.packageName)return false
        val known=setOf(fromDisplay,toDisplay)
        if(read(known).none{it.display==fromDisplay&&it.task==task&&it.pkg==pkg})return false
        val cmd=ProcessBuilder("/system/bin/cmd","activity","display","move-stack",task.toString(),toDisplay.toString())
            .redirectErrorStream(true).start()
        try{
            cmd.inputStream.use{stream->val buf=ByteArray(1024);while(stream.read(buf)>=0)Unit}
            if(cmd.waitFor()!=0)return false
        }finally{cmd.destroy()}
        val deadline=SystemClock.elapsedRealtime()+2000L
        do{
            if(read(known).any{it.display==toDisplay&&it.task==task&&it.pkg==pkg})return true
            SystemClock.sleep(150L)
        }while(SystemClock.elapsedRealtime()<deadline)
        return false
    }
    override fun destroy(){
        if(Binder.getCallingUid() in intArrayOf(0,2000,host.applicationInfo.uid))android.os.Process.killProcess(android.os.Process.myPid())
    }
}
