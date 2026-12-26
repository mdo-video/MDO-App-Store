package it.mdovideo.store
fun main(){
    val signer="a".repeat(64)
    fun valid(repo:String="Acqua",pkg:String="app.acqua",code:Long=64,cert:String=signer)=
        LiveReleasePolicy.accepts("Acqua","app.acqua",63,signer,repo,pkg,code,cert)
    check(valid())
    check(!valid(code=63));check(!valid(code=62))
    check(!valid(repo="Other"));check(!valid(pkg="app.other"))
    check(!valid(cert="b".repeat(64)))
    check(LiveReleasePolicy.shouldAnnounce(116,117,0))
    check(!LiveReleasePolicy.shouldAnnounce(116,117,117))
    check(!LiveReleasePolicy.shouldAnnounce(117,117,0))
    check(!LiveReleasePolicy.shouldAnnounce(118,117,0))
    check(LiveReleasePolicy.shouldAnnounce(116,118,117))
    println("Live release checks passed")
}
