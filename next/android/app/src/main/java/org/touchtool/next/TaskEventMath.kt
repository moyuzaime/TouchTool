package org.touchtool.next

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.*

/** 系统回调调度和原始传感器采样门限，可用模拟值测试。 */
internal object TaskEventMath {
    val buttons=mapOf(96 to ("BUTTON_SOUTH" to "A（下方）"),97 to ("BUTTON_EAST" to "B（右侧）"),
        99 to ("BUTTON_WEST" to "X（左侧）"),100 to ("BUTTON_NORTH" to "Y（上方）"),
        19 to ("DPAD_UP" to "十字键上"),20 to ("DPAD_DOWN" to "十字键下"),
        21 to ("DPAD_LEFT" to "十字键左"),22 to ("DPAD_RIGHT" to "十字键右"),
        102 to ("SHOULDER_LEFT" to "LB（左肩）"),103 to ("SHOULDER_RIGHT" to "RB（右肩）"),
        104 to ("TRIGGER_LEFT" to "LT（左扳机）"),105 to ("TRIGGER_RIGHT" to "RT（右扳机）"),
        106 to ("STICK_LEFT" to "LS（左摇杆按下）"),107 to ("STICK_RIGHT" to "RS（右摇杆按下）"),
        108 to ("START" to "开始"),109 to ("SELECT" to "选择"))

    // 周期卡已经越过初次时间时，跳过过近的下一次触发。
    fun nextAlarm(start:Long,period:Long,now:Long):Long {
        if (start>=now || period<=0L) return start
        val remaining=(period-(now-start)%period)%period
        return now+remaining+if(remaining<30000)period else 0L
    }


    // 日出日落按 test 的 NOAA 近似式取当地零点，先选择日期再应用分钟偏移。
    fun solar(now:Long,lat:Double,lon:Double,rise:Boolean,offset:Int,zone:TimeZone=TimeZone.getDefault()):Long {
        val date=Calendar.getInstance(zone).apply { timeInMillis=now }
        fun calculate():Long {
            val d=date[Calendar.DAY_OF_YEAR]
            val hour=lon/15
            val t=d+((if(rise)6.0 else 18.0)-hour)/24
            val m=0.9856*t-3.289
            val l=(m+1.916*sin(Math.toRadians(m))+0.020*sin(Math.toRadians(2*m))+282.634+360)%360
            val raw=Math.toDegrees(atan(0.91764*tan(Math.toRadians(l))))
            val ascension=(raw+(floor(l/90)-floor(raw/90))*90)/15
            val dec=0.39782*sin(Math.toRadians(l))
            val cosH=(cos(Math.toRadians(90.8333))-dec*sin(Math.toRadians(lat))) /
                (cos(asin(dec))*cos(Math.toRadians(lat)))
            val angle=Math.toDegrees(acos(cosH.coerceIn(-1.0,1.0)))
            val h=(if(rise)360-angle else angle)/15
            val local=h+ascension-0.06571*t-6.622-hour+zone.getOffset(date.timeInMillis)/3600000.0
            val start=(date.clone() as Calendar).apply{
                set(Calendar.HOUR_OF_DAY,0);set(Calendar.MINUTE,0);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0)
            }
            return start.timeInMillis+(((local%24)+24)%24*3600000).toLong()
        }
        var time=calculate()
        if(time<=now+30000){date.add(Calendar.DAY_OF_MONTH,1);time=calculate()}
        return time+offset*60000L
    }

    // 五段 cron 支持列表、范围和步长，日和周同时限制时按任一命中。
    class Cron(expression:String,private val zone:TimeZone){
        private val parts=expression.trim().split(Regex("""\s+""")).also{require(it.size==5)}
        private fun field(n:Int,min:Int,max:Int):Set<Int>{
            val choices=sortedSetOf<Int>()
            for(item in parts[n].split(',')){
                val range=item.substringBefore('/')
                val step=item.substringAfter('/',"1").toInt()
                require(step>0)
                val all=range=="*" || range=="?" && n in listOf(2,4)
                val a=if(all)min else range.substringBefore('-').toInt()
                val b=when {
                    all -> max
                    '-' in range -> range.substringAfter('-').toInt()
                    '/' in item -> max
                    else -> a
                }
                require(a in min..max && b in a..max)
                for(value in a..b step step) choices.add(if(n==4 && value==7)0 else value)
            }
            return choices
        }
        private val minutes=field(0,0,59)
        private val hours=field(1,0,23)
        private val days=field(2,1,31)
        private val months=field(3,1,12)
        private val weeks=field(4,0,7)
        private val restrictBoth=parts[2] !in listOf("*","?") && parts[4] !in listOf("*","?")
        fun after(now:Long):Long {
            val start=now-now%60000+60000
            val day=Calendar.getInstance(zone).apply { timeInMillis=start }
            repeat(8*366+1){
                val dom=day[Calendar.DAY_OF_MONTH] in days
                val dow=day[Calendar.DAY_OF_WEEK]-1 in weeks
                val eligible=if(restrictBoth)dom||dow else dom&&dow
                if(day[Calendar.MONTH]+1 in months && eligible){
                    val candidate=day.clone() as Calendar
                    for(h in hours)for(m in minutes){
                        candidate.set(Calendar.HOUR_OF_DAY,h)
                        candidate.set(Calendar.MINUTE,m)
                        if(candidate.timeInMillis>=start)return candidate.timeInMillis
                    }
                }
                day.add(Calendar.DAY_OF_MONTH,1)
            }
            return -1
        }
        fun next(now:Long,last:Long,catchUp:Boolean):Long {
            if(catchUp && last>0 && after(last) in 1 until now-60000)return now+1000
            return after(now)
        }
    }

    class Flip {
        private var current=0
        private var candidate=0
        private var stable=0
        private var since=0L
        private var last=-1500L
        fun sample(z:Double,now:Long):Int {
            val orientation=when {
                z>=-2.0->1
                z<=-9.80665*kotlin.math.cos(Math.toRadians(15.0))->2
                else->3
            }
            if(current==0){
                current=orientation
                candidate=orientation
                if(orientation!=3) stable=orientation
                return 0
            }
            if(candidate!=orientation){candidate=orientation;since=now;return 0}
            if(candidate==current || now-since<300)return 0
            current=orientation
            if(current==3)return 0
            val from=stable
            stable=current
            if(now-last<1500)return 0
            val mask=if(current==2) (if(from==1)5 else 4) else if(from==2)2 else 0
            if(mask!=0)last=now
            return mask
        }
    }

    // 倒立快判连续两帧，常规判定达到持续时长后需要离开滞回带才能重新触发。
    class Invert(index:Int, limits:LongArray) {
        private val angle=intArrayOf(30,40,55)[index.coerceIn(0,2)]
        private val release=angle+limits[0].coerceIn(0,90)
        private val dwell=limits[1].coerceIn(0,10000)
        private val window=limits[2].coerceIn(0,10000)
        private val fuse=limits[3].coerceIn(0,600)*1000
        private val count=limits[4].coerceIn(0,1000)
        private val pause=limits[5].coerceIn(0,600)*1000
        private val fires=ArrayDeque<Long>()
        private var pausedUntil=0L
        private var armed=true
        private var since=-1L
        private var wake=-1L
        private var hits=0

        fun screen(now:Long){wake=now;hits=0}

        fun sample(deg:Double,now:Long):Int {
            if(now<pausedUntil)return 0
            val quick=wake>=0 && now-wake<=window
            if(quick) {
                if(deg>angle){hits=0;return 0}
                if(++hits<2)return 0
                hits=0
            }else{
                if(deg>angle){
                    since=-1
                    if(deg>=release)armed=true
                    return 0
                }
                if(since<0)since=now
                if(!armed||now-since<dwell)return 0
            }
            since=-1
            armed=false
            if(fuse>0 && count>0){
                while(fires.isNotEmpty() && now-fires.first()>fuse)fires.removeFirst()
                if(fires.size>=count){fires.clear();pausedUntil=now+pause;return 0}
                fires.addLast(now)
            }
            return if(quick)2 else 1
        }
    }
}
