package android.graphics

object BitmapFactory {
    class Options {
        var inJustDecodeBounds: Boolean = false
        var outWidth: Int = 0
        var outHeight: Int = 0
    }

    fun decodeFile(path: String, options: Options): Boolean {
        options.outWidth = 1
        options.outHeight = 1
        return true
    }
}