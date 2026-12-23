package org.touchtool.next

/** 解出 Rust 返回的 UTF-16 选区，拒绝失效会话和越界数据。 */
internal fun decodeSelection(pair:Long,length:Int):Pair<Int,Int>?{
    val a=(pair shr 32).toInt()
    val b=pair.toInt()
    return if(a in 0..length && b in 0..length) a to b else null
}
