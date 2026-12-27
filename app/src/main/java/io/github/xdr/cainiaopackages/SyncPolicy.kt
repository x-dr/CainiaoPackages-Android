package io.github.xdr.cainiaopackages

import android.content.Context
import java.util.Locale

enum class AccountState(val label:String){SAVED("待验证"),VERIFIED("同步成功"),PARTIAL("部分更新"),EXPIRED("登录过期"),FAILED("同步失败"),NOT_LOGGED_IN("未登录")}
object AccountPolicy {
    fun state(identity:String?,storedIdentity:String?,storedState:AccountState?):AccountState =
        if(identity==null)AccountState.NOT_LOGGED_IN else if(identity==storedIdentity&&storedState!=null)storedState else AccountState.SAVED
    fun expired(channel:Channel,http:Int,code:String,authenticated:Boolean):Boolean =
        authenticated&&(http==401||when(channel){Channel.ZTO->code.uppercase(Locale.ROOT) in setOf("S208","S209");Channel.YTO->code=="10001";Channel.TAOBAO->code.contains("SESSION_EXPIRED")||code.contains("NO_LOGIN")
            Channel.JD -> code == "3"
            Channel.SF -> code == "121"
            Channel.FC -> false
            Channel.PDD -> code in setOf("40001","43025")
            Channel.MI -> code == "10001002"
            Channel.HW -> code in setOf("200001","200002","200003")
        })
    fun window(previous:List<Parcel>?,fullAt:Long,now:Long,force:Boolean):Int =
        if(!force&&previous!=null&&fullAt>0&&now-fullAt in 0L until 86400000L&&previous.all{it.signed})30 else 180
    fun merge(previous:List<Parcel>,fresh:List<Parcel>,full:Boolean):List<Parcel> {
        if(full) return fresh
        val ids=fresh.mapTo(hashSetOf()){it.id}
        return fresh+previous.filterNot{it.id in ids}
    }
    fun traceChannels(no:String, orderId:String, preferred:Set<Channel>, active:Set<Channel>,
                      linked:Set<Channel> = active):List<Channel> {
        val jdWaybill = JdExpress.traceNumber(no) != null
        if (jdWaybill && preferred.isEmpty()) {
            // A manual lookup has no source metadata. Never reroute a saved JD query on expiry.
            if (Channel.JD in linked && Channel.JD !in active) throw CarrierSessionRequired(Channel.JD)
            return listOfNotNull(when {
                Channel.JD in active -> Channel.JD
                Channel.TAOBAO in active -> Channel.TAOBAO
                else -> null
            })
        }
        val channels=mutableListOf<Channel>()
        if(waybillPattern.matches(no) && (no.startsWith("SF",true) || Channel.SF in preferred)) channels.add(Channel.SF)
        val jdOrder = Channel.JD in preferred && JdOrders.numericId(orderId) != null
        if(Channel.JD in active && (jdWaybill || jdOrder)) channels.add(Channel.JD)
        for(ch in listOf(Channel.PDD,Channel.MI,Channel.HW))
            if(orderId.startsWith(ch.name.lowercase()+":") && ch in preferred) channels.add(ch)
        if(no.isNotBlank()) {
            val providers=listOf(Channel.TAOBAO,Channel.YTO,Channel.ZTO)
            val matched=providers.filter { it in preferred && it in active }
            // An authenticated JD lookup must not forward the waybill to unrelated providers.
            val jdScoped = jdWaybill || Channel.JD in preferred
            channels.addAll(if(matched.isEmpty() && !jdScoped) providers else matched)
        }
        return channels.filter { it in active }
    }

    fun allowPublicYtoDetail(no: String, preferred: Set<Channel>, active: Set<Channel>): Boolean {
        val jdScoped = JdExpress.traceNumber(no) != null || Channel.JD in preferred
        return !jdScoped && no.startsWith("YT", true) && Channel.YTO !in active
    }

    fun manualChannels(no:String, active:Set<Channel>, linked:Set<Channel>):List<Channel> {
        if(JdExpress.traceNumber(no)!=null) return traceChannels(no,"",emptySet(),active,linked)
        val channels=mutableListOf<Channel>()
        val sf=no.startsWith("SF",true) && waybillPattern.matches(no)
        if(sf && Channel.SF in active) channels.add(Channel.SF)
        if(Channel.TAOBAO in active) channels.add(Channel.TAOBAO)
        if(!sf) {
            if(no.startsWith("YT",true)) channels.addAll(listOf(Channel.YTO,Channel.ZTO))
            else channels.addAll(listOf(Channel.ZTO,Channel.YTO))
        }
        return channels
    }
    fun arrivals(old:List<Parcel>, fresh:List<Parcel>):List<Parcel> {
        val previous=old.filterNot { it.sent }.associateBy { it.id }
        val orders=old.filter { !it.sent && it.orderId.isNotBlank() }.associateBy { it.orderId }
        return fresh.filter { p ->
            val before=previous[p.id] ?: orders[p.orderId]
            !p.sent && p.arrived && (before?.arrived!=true || (p.pickup.isNotBlank() && before.pickup!=p.pickup))
        }
    }
    fun normalized(value:String)=value.trim().uppercase(Locale.ROOT)
    fun numbers(values:List<String>)=values.map{it.trim()}.filter{it.isNotEmpty()&&!it.contains('\n')&&!it.contains('\r')}.distinctBy(::normalized)
    fun codes(values:List<String>,parcels:List<Parcel>):List<String> {
        val ready=parcels.filter{it.arrived&&!it.sent&&it.pickup.isNotBlank()}.associateBy{normalized(it.mailNo)}
        return numbers(values).mapNotNull{ready[normalized(it)]?.pickup}
    }
    fun archived(values:List<String>,parcels:List<Parcel>):Set<String> {
        val keys=numbers(values).map(::normalized).toSet()
        return parcels.filter{it.signed&&normalized(it.mailNo) in keys}.map{it.id}.toSet()
    }
}
object SessionLedger {
    private fun prefs(c:Context)=c.getSharedPreferences("account-checks-v2",Context.MODE_PRIVATE)
    @Synchronized fun state(c:Context,ch:Channel,id:String?):AccountState {
        val p=prefs(c)
        return AccountPolicy.state(id,p.getString(ch.name+".id",null),p.getString(ch.name+".state",null)?.let{runCatching{AccountState.valueOf(it)}.getOrNull()})
    }
    // KTX SharedPreferences.edit(commit = true) discards the boolean result of commit().
    @android.annotation.SuppressLint("UseKtx")
    @Synchronized fun record(c:Context,ch:Channel,id:String,state:AccountState) {
        check(prefs(c).edit().putString(ch.name+".id",id).putString(ch.name+".state",state.name).commit()){"无法保存账号状态"}
    }
    @android.annotation.SuppressLint("UseKtx")
    @Synchronized fun reset(c:Context,ch:Channel) {
        check(prefs(c).edit().remove(ch.name+".id").remove(ch.name+".state").commit()){"无法清除账号状态"}
    }
}
