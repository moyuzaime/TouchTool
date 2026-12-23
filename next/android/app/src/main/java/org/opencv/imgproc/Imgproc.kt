package org.opencv.imgproc

/** OpenCV 4.11 不带掩码的模板匹配重载。 */
internal object Imgproc {
    const val TM_SQDIFF = 0
    const val TM_CCOEFF_NORMED = 5
    @JvmStatic external fun matchTemplate_1(source:Long,target:Long,result:Long,method:Int)
}
