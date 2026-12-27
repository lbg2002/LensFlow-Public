package dev.lensflow.app.ui

// RGB offsets at black and white allow independent shadow and highlight tones.
data class FilmLook(val id:String,val name:String,val family:String,
    val saturation:Int,val contrast:Int,
    val r:Int,val g:Int,val b:Int,val wr:Int,val wg:Int,val wb:Int){
    fun matrix(amount:Float):FloatArray{
        require(amount in 0f..1f)
        val out=FloatArray(20)
        val luma=floatArrayOf(.213f,.715f,.072f)
        val low=intArrayOf(r,g,b)
        val high=intArrayOf(wr,wg,wb)
        val s=saturation/100f
        val c=contrast/100f
        for(i in 0..2){
            val tint=(high[i]-low[i])/255f
            for(j in 0..2){
                val unit=if(i==j)1f else 0f
                val value=c*(unit*s+(1-s)*luma[j])+tint*luma[j]
                out[5*i+j]=unit+amount*(value-unit)
            }
            out[5*i+4]=amount*(low[i]+128f*(1-c))
        }
        out[18]=1f
        return out
    }
}

object FilmLooks {
    val all=listOf(
        FilmLook("chrome","经典铬","胶片",76,109,2,8,15,3,2,-5),
        FilmLook("slide","浓彩反转","胶片",133,114,0,1,4,3,0,1),
        FilmLook("neg","复古负片","胶片",89,118,4,15,12,10,0,-12),
        FilmLook("amber","琥珀记忆","胶片",94,96,9,3,6,13,4,-16),
        FilmLook("gold","金色年代","胶片",114,103,6,2,9,12,6,-18),
        FilmLook("instant","拍立得","胶片",80,86,9,8,14,5,4,-13),
        FilmLook("silk","柔绢","人像",92,91,4,1,1,8,4,1),
        FilmLook("peach","白桃","人像",93,97,10,2,5,12,3,-2),
        FilmLook("porch","窗边","人像",86,102,5,6,9,15,9,3),
        FilmLook("cream","奶油","人像",79,87,6,5,0,13,9,-4),
        FilmLook("rose","玫瑰灰","人像",70,104,10,3,13,7,-1,5),
        FilmLook("breeze","清透","人像",102,105,1,7,9,7,9,12),
        FilmLook("cinema","宽银幕","电影",68,92,-2,5,8,5,1,-6),
        FilmLook("teal","青橙","电影",109,111,-12,14,22,19,3,-21),
        FilmLook("neon","霓虹夜","电影",126,116,11,-4,24,0,6,11),
        FilmLook("noir","暗夜蓝","电影",73,122,-9,3,18,-12,-4,10),
        FilmLook("dune","沙丘","电影",81,113,10,2,-6,18,5,-26),
        FilmLook("jade","墨绿","电影",88,120,-6,12,6,-5,4,-10),
        FilmLook("island","海岛","旅行",121,106,-5,9,16,1,9,8),
        FilmLook("forest","深林","旅行",112,112,0,10,2,3,6,-13),
        FilmLook("snow","初雪","旅行",78,95,0,4,12,6,11,16),
        FilmLook("sunset","落日","旅行",117,107,13,0,9,20,2,-19),
        FilmLook("mint","薄荷","旅行",84,90,-2,10,7,4,10,2),
        FilmLook("street","街拍","旅行",91,126,4,5,9,0,0,0),
        FilmLook("silver","银盐","黑白",0,111,0,0,0,0,0,0),
        FilmLook("ink","黑墨","黑白",0,144,0,0,0,0,0,0),
        FilmLook("mist","雾白","黑白",0,84,2,2,2,2,2,2),
        FilmLook("graphite","石墨","黑白",0,120,3,6,12,-4,-1,1),
        FilmLook("sepia","旧相纸","黑白",0,96,9,4,0,12,2,-18),
        FilmLook("platinum","铂金","黑白",0,102,7,7,9,-4,-4,-2)
    )
    val byId=all.associateBy{it.id}
    val ids=all.map{it.id}
    fun ordered(saved:List<String>)=(saved+ids).distinct().filter{it in byId}
    fun visible(order:List<String>,hidden:Set<String>)=ordered(order).filterNot{it in hidden}.map{byId.getValue(it)}
    fun move(order:List<String>,from:Int,to:Int)=order.toMutableList().apply{
        val id=removeAt(from)
        add(to,id)
    }.toList()
}
