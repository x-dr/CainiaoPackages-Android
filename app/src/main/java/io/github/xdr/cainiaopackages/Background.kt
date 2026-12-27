package io.github.xdr.cainiaopackages

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.work.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

object ParcelNotifications {
    private const val CHANNEL="parcel_arrival"
    fun enabled(c:Context)=c.getSharedPreferences("settings",Context.MODE_PRIVATE).getBoolean("background",false)
    fun preview(c:Context)=c.getSharedPreferences("settings",Context.MODE_PRIVATE).getBoolean("arrival-preview",false)
    fun setPreview(c:Context,on:Boolean){
        c.getSharedPreferences("settings",Context.MODE_PRIVATE).edit { putBoolean("arrival-preview",on) }
    }
    internal fun description(p:Parcel) = listOf(p.company,p.title,
        if(p.pickup.isEmpty()) "取件码请查看短信或驿站通知" else "取件码 "+p.pickup,
        p.station).filter(String::isNotBlank).joinToString(" · ")
    fun setEnabled(c:Context,enabled:Boolean){
        c.getSharedPreferences("settings",Context.MODE_PRIVATE).edit { putBoolean("background",enabled) }
        val wm=WorkManager.getInstance(c)
        if(enabled) wm.enqueueUniquePeriodicWork("parcel-refresh",ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<RefreshWorker>(30,TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        else wm.cancelUniqueWork("parcel-refresh")
    }
    fun notifyArrivals(c:Context,old:List<Parcel>,fresh:List<Parcel>){
        if(!enabled(c)) return
        if(Build.VERSION.SDK_INT>=33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) return
        val arrivals=AccountPolicy.arrivals(old,fresh)
        val count=arrivals.size
        if(count==0) return
        val manager=c.getSystemService(NotificationManager::class.java)?:return
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"包裹到站",NotificationManager.IMPORTANCE_DEFAULT))
        val open=PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun notification()=NotificationCompat.Builder(c,CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("包裹到站").setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open).setAutoCancel(true)
        if (preview(c)) for (p in arrivals) {
            val text=description(p)
            manager.notify("arrival",p.id.hashCode(),notification().setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text)).build())
        } else manager.notify(101,notification().setContentText("有 "+count+" 件包裹到站或取件信息更新").build())
    }
}
class RefreshWorker(c:Context,p:WorkerParameters):CoroutineWorker(c,p) {
    override suspend fun doWork():Result {
        if(!ParcelNotifications.enabled(applicationContext)||!ParcelRepository.canSync(applicationContext)) return Result.success()
        return try { ParcelRepository.refresh(applicationContext);Result.success() }
        catch(e:CancellationException){throw e}
        catch(_:SessionRequired){Result.success()}
        catch(_:ApiFailure){Result.success()}
        catch(_:Exception){if(runAttemptCount<2) Result.retry() else Result.failure()}
    }
}
