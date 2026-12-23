package org.opencv.core

/** 对应项目 OpenCV 4.11 的矩阵 JNI。矩阵仅在创建线程内使用和释放。 */
internal object Mat {
    init { System.loadLibrary("opencv_java4") }

    @JvmStatic external fun n_Mat():Long
    @JvmStatic external fun n_Mat(rows:Int,cols:Int,type:Int):Long
    @JvmStatic external fun nPutB(mat:Long,row:Int,col:Int,count:Int,data:ByteArray):Int
    @JvmStatic external fun nGetB(mat:Long,row:Int,col:Int,count:Int,data:ByteArray):Int
    @JvmStatic external fun nGetF(mat:Long,row:Int,col:Int,count:Int,data:FloatArray):Int
    @JvmStatic external fun n_delete(mat:Long)
}
