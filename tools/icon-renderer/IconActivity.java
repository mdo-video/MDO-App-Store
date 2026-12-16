package it.mdovideo.iconrenderer;
import android.app.Activity;
import android.os.Bundle;
import android.content.pm.PackageInfo;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

public final class IconActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        File out=new File(getFilesDir(),"icon.png");
        File done=new File(getFilesDir(),"result.txt");
        out.delete();done.delete();
        String result="OK";
        try {
            File apk=new File(getFilesDir(),"input.apk");
            PackageInfo pkg=getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(),0);
            if(pkg==null || pkg.applicationInfo==null || pkg.applicationInfo.icon==0)
                throw new IllegalStateException("No declared launcher icon");
            ApplicationInfo info=pkg.applicationInfo;
            info.sourceDir=apk.getAbsolutePath();
            info.publicSourceDir=apk.getAbsolutePath();
            // The APK is never installed or executed. Android loads its resource table.
            Drawable icon=getPackageManager().getResourcesForApplication(info).getDrawable(info.icon,null);
            if(icon==null)throw new IllegalStateException("Launcher drawable unavailable");
            Bitmap bitmap=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888);
            icon.setBounds(0,0,96,96);
            icon.draw(new Canvas(bitmap));
            try(FileOutputStream file=new FileOutputStream(out)) {
                if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,file))throw new IllegalStateException("PNG encoding failed");
            }
            bitmap.recycle();
        } catch(Throwable e) {
            out.delete();result="ERROR: "+e.getClass().getSimpleName()+": "+e.getMessage();
        }
        File marker=new File(getFilesDir(),"result.tmp");
        try(FileOutputStream file=new FileOutputStream(marker)) {
            file.write(result.getBytes(StandardCharsets.UTF_8));
        }catch(Exception ignored){}
        marker.renameTo(done);
        finish();
    }
}
