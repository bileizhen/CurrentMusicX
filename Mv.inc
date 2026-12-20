#import <CoreVideo/CoreVideo.h>
// One retained AVPlayer per composition. All access is serialized by its owning coroutine.
JNIEXPORT jlong JNICALL Java_Audio_mvOpen(JNIEnv *env,jobject o,jstring s){
 @autoreleasepool{
 const jchar *chars=(*env)->GetStringChars(env,s,NULL);
 NSString *str=[[NSString alloc]initWithCharacters:chars length:(*env)->GetStringLength(env,s)];
 (*env)->ReleaseStringChars(env,s,chars);
 NSURL *src=str.isAbsolutePath?[NSURL fileURLWithPath:str]:[NSURL URLWithString:str];
 if(!src)return 0;
 AVPlayerItem *item=[AVPlayerItem playerItemWithURL:src];
 AVPlayerItemVideoOutput *out=[[AVPlayerItemVideoOutput alloc]initWithPixelBufferAttributes:@{(id)kCVPixelBufferPixelFormatTypeKey:@(kCVPixelFormatType_32BGRA)}];
 [item addOutput:out];
 AVPlayer *p=[AVPlayer playerWithPlayerItem:item];p.muted=YES;p.volume=0;
 return (jlong)(__bridge_retained void *)p;
 }}
JNIEXPORT void JNICALL Java_Audio_mvClose(JNIEnv *env,jobject o,jlong handle){
 @autoreleasepool{AVPlayer *p=(__bridge_transfer AVPlayer *)(void *)handle;[p pause];[p replaceCurrentItemWithPlayerItem:nil];}
}
JNIEXPORT jbyteArray JNICALL Java_Audio_mvFrame(JNIEnv *env,jobject o,jlong handle,jdouble pos,jfloat rate,jboolean jump){
 @autoreleasepool{
 AVPlayer *p=(__bridge AVPlayer *)(void *)handle; AVPlayerItem *item=p.currentItem;
 if(item.status==AVPlayerItemStatusFailed)return (*env)->NewByteArray(env,0);
 if(item.status!=AVPlayerItemStatusReadyToPlay)return NULL;
 double dur=CMTimeGetSeconds(item.duration);
 if(isfinite(dur)&&dur>0)pos=fmod(pos,dur);
 CMTime t=p.currentTime;
 if(jump||fabs(CMTimeGetSeconds(t)-pos)>(rate==0?.15:1.8)){
  t=CMTimeMakeWithSeconds(pos,600);
  [p seekToTime:t toleranceBefore:kCMTimeZero toleranceAfter:CMTimeMake(1,12)];
 }
 if(p.rate!=rate)p.rate=rate;
 AVPlayerItemVideoOutput *out=(AVPlayerItemVideoOutput *)item.outputs.firstObject;
 if(![out hasNewPixelBufferForItemTime:t])return NULL;
 CVPixelBufferRef b=[out copyPixelBufferForItemTime:t itemTimeForDisplay:NULL];
 if(!b)return NULL;
 size_t w=CVPixelBufferGetWidth(b),h=CVPixelBufferGetHeight(b);
 jbyteArray a=NULL;
 if(w*h<=4096*2160&&CVPixelBufferLockBaseAddress(b,kCVPixelBufferLock_ReadOnly)==kCVReturnSuccess){
  int dims[2]={(int)w,(int)h};
  a=(*env)->NewByteArray(env,8+w*h*4);
  if(a){
   (*env)->SetByteArrayRegion(env,a,0,8,(jbyte *)dims);
   size_t stride=CVPixelBufferGetBytesPerRow(b);
   jbyte *data=CVPixelBufferGetBaseAddress(b);
   if(stride==4*w)(*env)->SetByteArrayRegion(env,a,8,w*h*4,data);
   else for(int y=0;y<h;y++)(*env)->SetByteArrayRegion(env,a,8+y*w*4,w*4,data+y*stride);
  }
  CVPixelBufferUnlockBaseAddress(b,kCVPixelBufferLock_ReadOnly);
 }
 CVPixelBufferRelease(b);return a;
 }}
