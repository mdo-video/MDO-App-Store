package it.mdovideo.store

/** A direct manifest may advance an existing catalog entry, never change its identity. */
internal object LiveReleasePolicy {
    fun accepts(repo:String,pkg:String,code:Long,signer:String,newRepo:String,newPkg:String,newCode:Long,newSigner:String):Boolean =
        repo==newRepo && pkg==newPkg && signer==newSigner && newCode>code
    fun shouldAnnounce(installed:Long,available:Long,announced:Long):Boolean = available>installed && available>announced
}
