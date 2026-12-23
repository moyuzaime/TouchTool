package org.touchtool.next

import android.content.*
import android.os.*
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread
import android.content.pm.PackageManager
import org.json.JSONObject
import rikka.shizuku.Shizuku

/** 特权动作沿用既有授权，不从后台动作主动拉起授权页。 */
internal object TaskPrivileged {
    private const val NO_DISPLAY="任务未运行在虚拟屏，无法发送手柄输入"
    private const val NO_CHANNEL="当前没有可用的手柄输出通道，请启用 Root 或 Shizuku 并确认系统版本"
    private const val NO_STICK="事件注入通道暂不支持摇杆，请改用虚拟手柄设备"

    internal fun allowed()=TaskStore.isolated==null && runCatching {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    private fun gamepad(error:String)=JSONObject().put("branch",if(error.isEmpty())0 else 1)
        .put("成功",error.isEmpty()).put("失败",error.isNotEmpty()).put("失败原因",error)
    private fun shell(ok:Boolean=false,output:String="")=JSONObject().put("branch",if(ok)0 else 1).put("输出",output)

    // 同一进程复用非驻留服务，授权失效后不再下发任何任务。
    private val main=Handler(Looper.getMainLooper())
    private var bound:ITaskPrivileged?=null
    private var pending:CountDownLatch?=null
    private val connection=object:ServiceConnection{
        override fun onServiceConnected(name:ComponentName,binder:IBinder){
            synchronized(this){
                bound=if(allowed())ITaskPrivileged.Stub.asInterface(binder) else null
                pending?.countDown()
                pending=null
            }
        }
        override fun onServiceDisconnected(name:ComponentName){
            synchronized(this){bound=null;pending?.countDown();pending=null}
        }
    }

    private fun service(context:Context):ITaskPrivileged?{
        if(Looper.myLooper()==Looper.getMainLooper()||!allowed())return null
        val wait=synchronized(connection){
            bound?.takeIf{it.asBinder().isBinderAlive}?.let{return it}
            bound=null
            pending?:CountDownLatch(1).also{latch->
                pending=latch
                main.post{
                    runCatching{
                        check(allowed())
                        val args=Shizuku.UserServiceArgs(ComponentName(context.packageName,TaskActionService::class.java.name))
                            .processNameSuffix("task_actions").version(1).daemon(false)
                        Shizuku.bindUserService(args,connection)
                    }.onFailure{latch.countDown()}
                }
            }
        }
        wait.await(2500,TimeUnit.MILLISECONDS)
        return synchronized(connection){
            if(pending===wait)pending=null
            bound?.takeIf{allowed()}
        }
    }

    // 管道承载大输出，避免 Binder 事务大小限制。
    private fun execute(remote:ITaskPrivileged,job:ITaskLease,seconds:Int,stream:Boolean):JSONObject{
        val pipe=ParcelFileDescriptor.createPipe()
        val reader=FutureTask{ParcelFileDescriptor.AutoCloseInputStream(pipe[0]).bufferedReader().use{it.readText()}}
        thread(isDaemon=true){reader.run()}
        val ok=pipe[1].use{remote.action(job,it,seconds,stream)}
        return shell(ok,reader.get(2,TimeUnit.SECONDS))
    }

    private val names=listOf("A（下方）","B（右侧）","X（左侧）","Y（上方）","十字键上","十字键下","十字键左","十字键右",
        "L1（左肩）","R1（右肩）","L2（左扳机）","R2（右扳机）","L3（左摇杆按下）","R3（右摇杆按下）","Start","Select")

    /** 仅由本进程执行器调用，不能从广播或 Intent 提交命令。 */
    fun run(context:Context,id:String,a:JSONObject):JSONObject{
        val shellAction=id=="SHELL"
        fun fail()=if(shellAction)shell() else gamepad(NO_CHANNEL)
        val run=a.optLong("run")
        val screen=a.optInt("display")
        val args=a.optJSONArray("args")?:return fail()
        if(!shellAction&&(screen<=0||TaskDisplays.displayId(run)!=screen))return gamepad(NO_DISPLAY)
        if(!TaskRunner.valid(run)||!allowed())return fail()
        val literal=if(shellAction&&a.optBoolean("_literal"))args.optString(0) else ""
        if(shellAction&&(literal.isBlank()||literal.length>65536||'\u0000' in literal))return fail()
        val stick=args.optString(0)=="摇杆"
        val channel=args.optString(6)
        if(!shellAction){
            if(id!="SEND_GAMEPAD_INPUT")return fail()
            if(stick&&channel=="事件注入")return gamepad(NO_STICK)
            if(stick||channel=="虚拟手柄设备")return fail()
        }
        return runCatching{
            val remote=service(context)?:return fail()
            val open=java.util.concurrent.atomic.AtomicBoolean(true)
            val job=object:ITaskLease.Stub(){
                override fun active()=open.get()&&Binder.getCallingUid() in intArrayOf(0,2000)&&
                    TaskRunner.valid(run)&&allowed()&&(shellAction||TaskDisplays.displayId(run)==screen)
                override fun literal()=if(active())literal else ""
            }
            try{
                if(shellAction)execute(remote,job,args.optInt(1,30),args.optBoolean(2))
                else{
                    val buttons=TaskEventMath.buttons
                    val key=buttons.entries.find{it.value.first==args.optString(2)}?.key
                        ?:buttons.keys.elementAtOrNull(names.indexOf(args.optString(1)))?:return fail()
                    gamepad(if(remote.press(job,screen,key,args.optInt(5,80)))"" else "手柄事件注入失败")
                }
            }finally{open.set(false)}
        }.getOrElse{fail()}
    }
}

/** Shizuku 用户服务，不在应用清单注册；拒绝来自其他 UID 的请求。 */
class TaskActionService(private val host:Context):ITaskPrivileged.Stub(){
    private fun verify(){check(Binder.getCallingUid()==host.applicationInfo.uid)}

    override fun destroy(){
        if(Binder.getCallingUid() in intArrayOf(0,2000,host.applicationInfo.uid))
            android.os.Process.killProcess(android.os.Process.myPid())
    }

    // 即使输出截断也继续消费管道，防止子进程阻塞。
    private class Output{
        private val text=StringBuilder()
        private var truncated=false
        @Synchronized private fun add(s:String){
            val remain=1024*1024-text.length
            text.append(s,0,minOf(remain,s.length))
            if(s.length>remain)truncated=true
        }
        fun read(source:InputStream,error:Boolean)=thread(isDaemon=true){
            runCatching{
                source.bufferedReader().use{input->
                    val chunk=CharArray(4096)
                    var start=true
                    while(true){
                        val n=input.read(chunk)
                        if(n<0)break
                        if(!error)add(String(chunk,0,n))
                        else add(buildString{
                            for(i in 0 until n){
                                if(start)append("[ERR] ")
                                append(chunk[i])
                                start=chunk[i]=='\n'
                            }
                        })
                    }
                }
            }
        }
        @Synchronized fun result()=text.toString().trim()+if(truncated)"\n[输出已截断]" else ""
    }

    override fun action(job:ITaskLease,output:ParcelFileDescriptor,seconds:Int,stream:Boolean):Boolean{
        ParcelFileDescriptor.AutoCloseOutputStream(output).use{sink->
            verify()
            val command=job.literal()
            if(command.isNullOrBlank()||!job.active())return false
            val deadline=SystemClock.elapsedRealtime()+seconds.coerceAtLeast(if(stream)0 else 1)*1000L
            val child=ProcessBuilder("/system/bin/sh","-c",command).redirectErrorStream(!stream).start()
            // Android 7 通过 exitValue 判定进程状态。
            fun alive()=try{child.exitValue();false}catch(_:IllegalThreadStateException){true}
            fun terminate(){if(android.os.Build.VERSION.SDK_INT>=26)child.destroyForcibly() else child.destroy()}
            val buffer=Output()
            val ok=try{
                child.outputStream.close()
                val stdout=buffer.read(child.inputStream,false)
                val stderr=if(stream)buffer.read(child.errorStream,true) else null
                while(alive()&&job.active()){
                    val remain=deadline-SystemClock.elapsedRealtime()
                    if(remain<=0L)break
                    SystemClock.sleep(minOf(100L,remain))
                }
                val complete=if(alive()) {
                    terminate()
                    false
                }else child.exitValue()==0&&job.active()
                stdout.join(500)
                stderr?.join(500)
                complete
            }finally{
                if(alive())terminate()
                child.inputStream.close()
                child.errorStream.close()
            }
            sink.write(buffer.result().toByteArray())
            return ok
        }
    }

    // 只向任务的虚拟屏发送预定义手柄键。设置屏号失败时不能回落到主屏。
    override fun press(job:ITaskLease,screen:Int,key:Int,duration:Int):Boolean{
        verify()
        if(screen<=0||key !in TaskEventMath.buttons||!job.active())return false
        val input=host.getSystemService(Context.INPUT_SERVICE)?:return false
        val assign=InputEvent::class.java.getMethod("setDisplayId",Integer.TYPE)
        val inject=input.javaClass.getMethod("injectInputEvent",InputEvent::class.java,Integer.TYPE)
        val now=SystemClock.uptimeMillis()
        val hold=duration.coerceIn(20,2000)
        fun event(action:Int,time:Long)=KeyEvent(now,time,action,key,0).apply{
            source=InputDevice.SOURCE_GAMEPAD
            assign.invoke(this,screen)
        }
        val down=event(KeyEvent.ACTION_DOWN,now)
        val up=event(KeyEvent.ACTION_UP,now+hold)
        if(!job.active()||inject.invoke(input,down,0)!=true)return false
        SystemClock.sleep(hold.toLong())
        return inject.invoke(input,up,0)==true
    }
}
