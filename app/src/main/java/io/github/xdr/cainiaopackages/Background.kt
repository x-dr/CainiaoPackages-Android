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
import androidx.work.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

object ParcelNotifications {
    private const val CHANNEL="parcel_arrival"
    fun enabled(c:Context)=c.getSharedPreferences("settings",Context.MODE_PRIVATE).getBoolean("background",false)
    fun setEnabled(c:Context,enabled:Boolean){
        c.getSharedPreferences("settings",Context.MODE_PRIVATE).edit().putBoolean("background",enabled).apply()
        val wm=WorkManager.getInstance(c)
        if(enabled) wm.enqueueUniquePeriodicWork("parcel-refresh",ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<RefreshWorker>(30,TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        else wm.cancelUniqueWork("parcel-refresh")
    }
    fun notifyArrivals(c:Context,old:List<Parcel>,fresh:List<Parcel>){
        if(!enabled(c)) return
        if(Build.VERSION.SDK_INT>=33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) return
        val previous=old.associateBy{it.mailNo}
        val count=fresh.count{p->p.arrived && (previous[p.mailNo]?.arrived!=true || (p.pickup.isNotBlank()&&previous[p.mailNo]?.pickup!=p.pickup))}
        if(count==0) return
        val manager=c.getSystemService(NotificationManager::class.java)?:return
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"包裹到站",NotificationManager.IMPORTANCE_DEFAULT))
        val open=PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n=NotificationCompat.Builder(c,CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("包裹到站").setContentText("有 "+count+" 件包裹到站或取件信息更新")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build()
        manager.notify(101,n)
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
