package com.osman.antalia.tts;
import android.content.Context;
import android.os.SystemClock;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Iterator;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

final class PocketCore {
    static final int RATE=24000;
    interface AudioSink { boolean deliver(float[] audio); }
    private static PocketCore instance;
    static synchronized PocketCore shared(Context c) {
        if(instance==null) instance=new PocketCore(c.getApplicationContext());
        return instance;
    }
    private final Context context;
    private File modelDir;
    private long handle;
    private int currentThreads;
    private volatile String profile="";
    private PocketCore(Context c){context=c;}
    String lastProfile(){return profile;}
    private static String hash(File f) throws Exception {
        MessageDigest d=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(f)){byte[] buf=new byte[65536];int n;while((n=in.read(buf))!=-1)d.update(buf,0,n);}
        StringBuilder s=new StringBuilder(64);for(byte x:d.digest())s.append(String.format(Locale.ROOT,"%02x",x&255));return s.toString();
    }
    private void install() throws Exception {
        if(modelDir!=null)return;
        JSONObject manifest;
        try(InputStream in=context.getAssets().open("pocket/manifest.json")){
            ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);manifest=new JSONObject(out.toString("UTF-8"));
        }
        File root=new File(context.getFilesDir(),"pocket-tr-v1");
        JSONObject sha=manifest.getJSONObject("sha256");
        Iterator<String> it=sha.keys();
        while(it.hasNext()){
            String name=it.next();
            if(!name.matches("[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)?")||name.contains(".."))throw new IOException("Invalid Pocket asset");
            File dest=new File(root,name);
            if(dest.isFile()&&hash(dest).equals(sha.getString(name)))continue;
            File dir=dest.getParentFile();if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Pocket asset directory");
            File temp=new File(dir,dest.getName()+".part");
            try{
                try(InputStream in=context.getAssets().open("pocket/"+name);FileOutputStream out=new FileOutputStream(temp)){byte[] buf=new byte[65536];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);out.getFD().sync();}
                if(!hash(temp).equals(sha.getString(name)))throw new IOException("Pocket SHA mismatch: "+name);
                Files.move(temp.toPath(),dest.toPath(),StandardCopyOption.REPLACE_EXISTING);
            }finally{if(temp.exists())temp.delete();}
        }
        modelDir=root;
    }
    synchronized void prepare(int threads)throws Exception{
        threads=Math.max(1,Math.min(4,threads));
        if(handle!=0&&currentThreads==threads)return;
        install();
        try{System.loadLibrary("antalia_pocket_jni");}catch(LinkageError e){throw new IOException("Pocket JNI unavailable",e);}
        if(handle!=0){nativeDestroy(handle);handle=0;}
        handle=nativeCreate(modelDir.getAbsolutePath(),threads);
        if(handle==0)throw new IOException("Pocket initialization failed");
        currentThreads=threads;
    }
    synchronized void speak(String text,String voice,float speed,float pitch,int threads,AtomicBoolean stop,AudioSink sink)throws Exception{
        String id=TtsVoiceRegistry.pocketId(voice);
        if(id==null)throw new IllegalArgumentException("Unknown Pocket voice");
        if(stop.get()||text.trim().isEmpty())return;
        long start=SystemClock.elapsedRealtime();prepare(threads);if(stop.get())return;
        long[] frames={0};
        // A bounded queue lets the next complete phrase synthesize during playback.
        java.util.concurrent.ArrayBlockingQueue<float[]> queue=new java.util.concurrent.ArrayBlockingQueue<>(4);
        java.util.concurrent.atomic.AtomicReference<Throwable> failure=new java.util.concurrent.atomic.AtomicReference<>();
        AtomicBoolean done=new AtomicBoolean(false), localStop=new AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicReference<String> nativeStats=new java.util.concurrent.atomic.AtomicReference<>("");
        Thread producer=new Thread(()->{
            try {
                String error=nativeSpeak(handle,text.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8),id+".wav",speed,pitch,localStop,audio->{
                    try {while(!stop.get()&&!localStop.get()){if(queue.offer(audio,50,java.util.concurrent.TimeUnit.MILLISECONDS))return true;}}
                    catch(InterruptedException e){Thread.currentThread().interrupt();}
                    localStop.set(true);return false;
                });
                nativeStats.set(nativeProfile(handle));
                if(error!=null&&!localStop.get())failure.set(new IOException(error));
            }catch(Throwable e){failure.set(e);}finally{done.set(true);}
        },"pocket-pcm-producer");
        producer.start();
        try {
            while(!stop.get()&&(!done.get()||!queue.isEmpty())){
                float[] audio=queue.poll(50,java.util.concurrent.TimeUnit.MILLISECONDS);
                if(audio==null)continue;
                if(!sink.deliver(audio)){localStop.set(true);break;}
                frames[0]+=audio.length;
            }
        } finally {
            localStop.set(true);queue.clear();
            boolean interrupted=false;while(producer.isAlive()){try{producer.join();}catch(InterruptedException e){interrupted=true;}}
            if(interrupted)Thread.currentThread().interrupt();
        }
        if(!stop.get()&&failure.get()!=null)throw new IOException("Pocket synthesis failed",failure.get());
        if(!stop.get()&&frames[0]==0)throw new IOException("Pocket produced no PCM");
        profile=nativeStats.get()+" · PCM "+frames[0]+" · elapsed "+(SystemClock.elapsedRealtime()-start)+"ms";
    }
    private static native long nativeCreate(String modelDir,int threads);
    private static native void nativeDestroy(long handle);
    private static native String nativeProfile(long handle);
    private static native String nativeSpeak(long handle,byte[] text,String voice,float speed,float pitch,AtomicBoolean stop,AudioSink sink);
}
