package org.touchtool.next

import android.app.Application
import android.os.Bundle
import androidx.test.runner.AndroidJUnitRunner
import java.io.File
import java.util.UUID

/** 在应用初始化前隔离整轮仪表测试，避免读写用户任务。 */
class TaskTestRunner : AndroidJUnitRunner() {
    override fun callApplicationOnCreate(app:Application) {
        TaskStore.isolated=File(app.cacheDir,"tasks-test-"+UUID.randomUUID())
        super.callApplicationOnCreate(app)
    }
    override fun finish(resultCode:Int, results:Bundle?) {
        TaskStore.isolated?.let { folder->
            TaskStore.flush()
            if(folder.name.startsWith("tasks-test-") && folder.parentFile==targetContext.cacheDir)folder.deleteRecursively()
        }
        super.finish(resultCode,results)
    }
}
