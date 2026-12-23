package org.touchtool.next

import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone
import java.time.Instant

/** 合成时间和重力采样，不注册接收器、不读取设备位置。 */
class TaskEventMathTest {
    @Test fun periodicAndSolar(){
        assertEquals(180000L,TaskEventMath.nextAlarm(0,60000,100000))
        assertEquals(120000L,TaskEventMath.nextAlarm(0,60000,90000))
        val start=Instant.parse("2026-03-20T00:00:00Z").toEpochMilli()
        val utc=TimeZone.getTimeZone("UTC")
        val sunrise=TaskEventMath.solar(start,0.0,0.0,true,0,utc)
        val sunset=TaskEventMath.solar(start,0.0,0.0,false,0,utc)
        assertTrue((sunrise-start)/3600000 in 5L..6L)
        assertTrue((sunset-start)/3600000 in 17L..18L)
        assertEquals(sunset+120000,TaskEventMath.solar(start,0.0,0.0,false,2,utc))
    }

    @Test fun cronStepsDaysAndCatchUp(){
        val utc=TimeZone.getTimeZone("UTC")
        val start=Instant.parse("2026-03-20T00:00:00Z").toEpochMilli()
        val cron=TaskEventMath.Cron("*/15 0-5 1 * 5",utc)
        assertEquals(start+900000,cron.after(start))
        assertEquals(start+1801000,cron.next(start+1800000,start,true))
        assertEquals(start+900000,cron.next(start,start-1000,true))
        assertEquals(-1,TaskEventMath.Cron("0 0 30 2 ?",utc).after(start))
        assertTrue(runCatching{TaskEventMath.Cron("*/0 * * * *",utc)}.isFailure)
    }

    @Test fun flipTransitionAndCooldown(){
        val flip=TaskEventMath.Flip()
        assertEquals(0,flip.sample(9.81,0))
        assertEquals(0,flip.sample(-9.81,1))
        assertEquals(0,flip.sample(-9.81,300))
        assertEquals(5,flip.sample(-9.81,301))
        assertEquals(0,flip.sample(9.81,302))
        assertEquals(0,flip.sample(9.81,602))
    }

    @Test fun invertReleaseWakeAndFuse(){
        val rule=TaskEventMath.Invert(1,longArrayOf(3,200,400,10,2,30))
        assertEquals(0,rule.sample(30.0,0))
        assertEquals(1,rule.sample(30.0,200))
        assertEquals(0,rule.sample(42.0,300))
        assertEquals(0,rule.sample(30.0,600))
        assertEquals(0,rule.sample(30.0,850))
        rule.screen(1000)
        assertEquals(0,rule.sample(30.0,1001))
        assertEquals(2,rule.sample(30.0,1020))
        rule.sample(80.0,1500)
        rule.sample(0.0,1600)
        assertEquals(0,rule.sample(0.0,1900))
    }
}
