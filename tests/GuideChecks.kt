package it.mdovideo.store

fun main(names:Array<String>){
    check(names.isNotEmpty())
    for(name in names){
        val guide=checkNotNull(AppGuides.find(name)){"Missing guide for $name"}
        check(guide.summary.length in 25..145 && guide.about.isNotBlank())
        check(guide.steps.size==3 && guide.steps.all{it.title.isNotBlank() && it.instruction.isNotBlank()})
    }
    check(AppGuides.find("Booth Camera") != AppGuides.find("Booth Tablet"))
    check(AppGuides.find("Booth Control") != AppGuides.find("Booth Tablet"))
    check(AppGuides.find("MDO AI") != AppGuides.find("MDO App Store"))
    check(AppGuides.find("InTempo")==AppGuides.find("Jarvis"))
    check(AppGuides.find("Silent")!!.matches("MICROFONO"))
    check(AppGuides.find("Share")!!.matches("iPhone"))
    check(AppGuides.find("Unknown")==null)
    println("Verified guides for all ${names.size} catalog labels")
}
