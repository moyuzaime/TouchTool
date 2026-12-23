package org.touchtool.next

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONObject

/** 仅在系统授权并绑定后发送到已启用的匹配卡。通知操作始终实时查询。 */
class TaskNotifications:NotificationListenerService(){
    companion object {
        @Volatile private var active:TaskNotifications?=null
        fun perform(kind:String,pkg:String,value:String):Boolean {
            val service=active?:return false
            if(kind=="NOTIFICATION_CLEAR"&&pkg.isEmpty()){service.cancelAllNotifications();return true}
            for(item in service.activeNotifications.orEmpty()){
                if(pkg.isNotEmpty()&&item.packageName!=pkg)continue
                if(kind=="NOTIFICATION_CLEAR"){service.cancelNotification(item.key);continue}
                val actions=item.notification.actions?:continue
                if(kind=="NOTIFICATION_BUTTON"){
                    val index=value.toIntOrNull()?:return false
                    val action=actions.getOrNull(index)?.actionIntent?:continue
                    action.send(service,0,null)
                    return true
                }
                if(kind!="NOTIFICATION_REPLY"||value.isBlank())return false
                for(action in actions){
                    val input=action.remoteInputs?.firstOrNull()?:continue
                    val pending=action.actionIntent?:continue
                    val intent=Intent()
                    RemoteInput.addResultsToIntent(arrayOf(input),intent,Bundle().apply{putCharSequence(input.resultKey,value)})
                    pending.send(service,0,intent)
                    return true
                }
            }
            return kind=="NOTIFICATION_CLEAR"
        }
    }
    override fun onListenerConnected(){active=this}
    override fun onListenerDisconnected(){if(active===this)active=null}
    override fun onDestroy(){if(active===this)active=null;super.onDestroy()}
    @Suppress("DEPRECATION")
    override fun onNotificationPosted(sbn:StatusBarNotification){
        if(active!==this||!TaskTriggers.listening("NOTIFICATION_START"))return
        val extras=sbn.notification.extras?:return
        val details=JSONObject()
        for(key in extras.keySet()){
            val v=extras.get(key)
            if(v is CharSequence||v is Number||v is Boolean)details.put(key,v.toString())
        }
        TaskTriggers.event("NOTIFICATION_START",JSONObject().put("pkg",sbn.packageName).put("type",0)
            .put("text",extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()).put("details",details))
    }
}