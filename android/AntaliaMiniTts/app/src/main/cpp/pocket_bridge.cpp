// Pinned PocketTTS.cpp runtime, adapted for the published Turkish bundle.
#include <exception>
#include "pocket_tts.cpp"
#include "sonic.h"
static std::unique_ptr<pocket_tts::PocketTTS> make_engine(const std::string& path,int threads,bool optimized=true){
    pocket_tts::Config cfg;
    cfg.models_dir=path;cfg.voices_dir=path+"/voices";cfg.tokenizer_path=path+"/tokenizer.model";
    cfg.precision="int8";cfg.temperature=.7f;cfg.lsd_steps=1;cfg.num_threads=std::clamp(threads,1,4);
    cfg.max_text_tokens=50;cfg.sentence_pause_ms=150;cfg.voice_cache=false;cfg.low_latency=optimized;
    return std::make_unique<pocket_tts::PocketTTS>(cfg);
}
#ifdef __ANDROID__
#include <jni.h>
#include <android/log.h>
extern "C" JNIEXPORT jlong JNICALL Java_com_osman_antalia_tts_PocketCore_nativeCreate(JNIEnv* e,jclass,jstring path,jint threads){
    const char* p=e->GetStringUTFChars(path,nullptr);if(!p)return 0;
    std::string dir(p);e->ReleaseStringUTFChars(path,p);
    try{return reinterpret_cast<jlong>(make_engine(dir,threads).release());}
    catch(const std::exception& ex){__android_log_print(ANDROID_LOG_ERROR,"PocketTTS","%s",ex.what());return 0;}
}
extern "C" JNIEXPORT jstring JNICALL Java_com_osman_antalia_tts_PocketCore_nativeProfile(JNIEnv* e,jclass,jlong h){
    auto* t=reinterpret_cast<pocket_tts::PocketTTS*>(h);return e->NewStringUTF(t?t->stream_profile().c_str():"");
}
extern "C" JNIEXPORT void JNICALL Java_com_osman_antalia_tts_PocketCore_nativeDestroy(JNIEnv*,jclass,jlong h){delete reinterpret_cast<pocket_tts::PocketTTS*>(h);}
extern "C" JNIEXPORT jstring JNICALL Java_com_osman_antalia_tts_PocketCore_nativeSpeak(JNIEnv* e,jclass,jlong h,jbyteArray text,jstring voice,jfloat speed,jfloat pitch,jobject stop,jobject sink){
    auto* t=reinterpret_cast<pocket_tts::PocketTTS*>(h);
    if(!t)return e->NewStringUTF("Pocket engine not loaded");
    std::string input(e->GetArrayLength(text),'\0');
    e->GetByteArrayRegion(text,0,input.size(),reinterpret_cast<jbyte*>(input.data()));
    const char* p=e->GetStringUTFChars(voice,nullptr);if(!p)return nullptr;
    std::string speaker(p);e->ReleaseStringUTFChars(voice,p);
    jclass sc=e->GetObjectClass(stop),ac=e->GetObjectClass(sink);
    jmethodID get=e->GetMethodID(sc,"get","()Z"),deliver=e->GetMethodID(ac,"deliver","([F)Z");
    if(!get||!deliver||e->ExceptionCheck())return nullptr;
    struct Reset{pocket_tts::PocketTTS* t;~Reset(){t->stop_requested={};}} reset{t};
    auto stopped=[&](){return e->ExceptionCheck()||e->CallBooleanMethod(stop,get)==JNI_TRUE;};
    t->stop_requested=stopped;bool accepted=true;
    auto send=[&](const float* a,size_t n){
        if(stopped())return false;jfloatArray arr=e->NewFloatArray(static_cast<jsize>(n));if(!arr)return false;
        e->SetFloatArrayRegion(arr,0,n,a);accepted=!e->ExceptionCheck()&&e->CallBooleanMethod(sink,deliver,arr)==JNI_TRUE;
        e->DeleteLocalRef(arr);return accepted&&!e->ExceptionCheck();
    };
    try{
        bool effects=std::abs(speed-1.f)>.001f||std::abs(pitch-1.f)>.001f;
        struct Sonic{sonicStream s=nullptr;~Sonic(){if(s)sonicDestroyStream(s);}} sonic;
        if(effects){sonic.s=sonicCreateStream(24000,1);if(!sonic.s)throw std::runtime_error("Sonic initialization failed");sonicSetSpeed(sonic.s,std::clamp(speed,.35f,3.f));sonicSetPitch(sonic.s,std::clamp(pitch,.5f,2.f));}
        std::vector<float> buf(4096);
        auto drain=[&](){while(sonicSamplesAvailable(sonic.s)>0){int n=sonicReadFloatFromStream(sonic.s,buf.data(),buf.size());if(n<=0)throw std::runtime_error("Sonic read failed");if(!send(buf.data(),n))return false;}return true;};
        t->stream(input,speaker,[&](const float* a,size_t n){if(stopped()||!accepted)return false;if(!effects)return send(a,n);if(!sonicWriteFloatToStream(sonic.s,a,n))throw std::runtime_error("Sonic write failed");return drain();});
        if(effects&&accepted&&!stopped()){if(!sonicFlushStream(sonic.s))throw std::runtime_error("Sonic flush failed");drain();}
        return nullptr;
    }catch(const std::exception& ex){__android_log_print(ANDROID_LOG_ERROR,"PocketTTS","%s",ex.what());return e->ExceptionCheck()?nullptr:e->NewStringUTF(ex.what());}
}
#else
int main(int argc,char** argv){
    if(argc!=2)return 2;
    try{
        auto t=make_engine(argv[1],4);
        std::vector<float> latent(24*32);for(size_t i=0;i<latent.size();++i)latent[i]=.4f*std::sin(float(i)*.123f);
        auto whole=t->test_decode(latent,24),split=t->test_decode(latent,8);
        if(!pocket_tts::PocketTTS::can_start_pcm(600,30720)||pocket_tts::PocketTTS::can_start_pcm(1500,30720)||pocket_tts::PocketTTS::can_start_pcm(1,1920))return 6;
        double error=0,signal=0;float peak_error=0;
        for(size_t i=0;i<whole.size();++i){if(!std::isfinite(whole[i])||!std::isfinite(split[i]))return 5;double d=whole[i]-split[i];error+=d*d;signal+=whole[i]*whole[i];peak_error=std::max(peak_error,float(std::abs(d)));}
        double relative=std::sqrt(error/std::max(signal,1e-10));
        std::cout<<"Pocket decoder relative RMS="<<relative<<" peak diff="<<peak_error<<"\n";
        if(relative>.03||peak_error>.05f)return 5;
        for(const char* voice:{"male_1.wav","male_1.wav","female_2.wav"}){
            size_t count=0;size_t packets=0;double energy=0;float peak=0;
            t->stream("Merhaba, bugün deniz oldukça sakin görünüyor.",voice,[&](const float* a,size_t n){for(size_t i=0;i<n;++i){if(!std::isfinite(a[i]))throw std::runtime_error("Nonfinite PCM");peak=std::max(peak,std::abs(a[i]));energy+=a[i]*a[i];}count+=n;++packets;return true;});
            std::cout<<"Pocket PCM "<<voice<<": "<<count<<" peak="<<peak<<" energy="<<energy<<"\n";
            if(count<4800||count>24000*60||peak<.0001f||energy<.0001||packets==0)return 3;
        }
        // Same deterministic text/voice and seed, warm cache: compare R11 vs R12.
        const std::string sample="Merhaba, bugün deniz oldukça sakin görünüyor. Türkçe seslendirme hızını ölçüyoruz.";
        auto compare=[&](pocket_tts::PocketTTS& engine,const char* name){
            engine.stream("Merhaba.","male_1.wav",[](const float*,size_t){return true;});
            pocket_tts::rng::seed(12345);
            auto start=std::chrono::steady_clock::now();double first=-1;size_t count=0;
            engine.stream(sample,"male_1.wav",[&](const float* a,size_t n){if(first<0)first=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-start).count();for(size_t i=0;i<n;++i)if(!std::isfinite(a[i]))throw std::runtime_error("Nonfinite benchmark PCM");count+=n;return true;});
            double elapsed=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-start).count();
            std::cout<<"Pocket benchmark "<<name<<" first_ms="<<first<<" total_ms="<<elapsed<<" RTF="<<elapsed/(count*1000.0/24000)<<" samples="<<count<<" "<<engine.stream_profile()<<"\n";
            if(count<4800)throw std::runtime_error("Empty benchmark");
        };
        compare(*t,"R12");t.reset();auto old=make_engine(argv[1],4,false);compare(*old,"R11");
        return 0;
    }catch(const std::exception& e){std::cerr<<e.what()<<"\n";return 4;}
}
#endif
