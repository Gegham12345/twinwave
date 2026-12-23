package app.twinwave.core

object QuickBatch {
    fun type(items:List<Item>):String {
        require(items.size in 1..Exchange.MAX_FILES)
        val types=items.map { it.type.substringBefore(';').trim().lowercase() }
        if(types.any { !it.matches(Regex("[a-z0-9.+_-]+/[a-z0-9.+_-]+")) })return "*/*"
        if(types.distinct().size==1)return types.first()
        val top=types.map { it.substringBefore('/') }.distinct()
        return if(top.size==1)top.single()+"/*" else "*/*"
    }
    fun skipDevice(manufacturer:String, model:String)=
        manufacturer.equals("Google",true) && model.contains("pixel",true)
}
