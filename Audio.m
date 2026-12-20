#import <AVFoundation/AVFoundation.h>
#import <AppKit/AppKit.h>
#import <jni.h>
static AVAudioPlayer *player;
static AVAudioPlayer *prepared;
static float speed=1;
static float level=0.7;
static BOOL ended;
@interface Sink : NSObject<AVAudioPlayerDelegate>
@end
@implementation Sink
-(void)audioPlayerDidFinishPlaying:(AVAudioPlayer*)p successfully:(BOOL)ok {if(p==player) ended=YES;}
@end
static Sink *sink;
static NSURL *url(JNIEnv *env,jstring s) {
 const jchar *bytes=(*env)->GetStringChars(env,s,NULL);
 NSString *value=[[NSString alloc] initWithCharacters:bytes length:(*env)->GetStringLength(env,s)];
 (*env)->ReleaseStringChars(env,s,bytes);
 return [NSURL fileURLWithPath:value];
}
#include "Equalizer.inc"
#include "Growing.inc"
JNIEXPORT jdouble JNICALL Java_Audio_load(JNIEnv *env,jobject o,jstring s){
 @autoreleasepool{
 stopStream();detachGraph();[player stop]; player=nil;ended=NO;
 if(!sink)sink=[Sink new];
 NSURL *file=url(env,s);
 @synchronized([Sink class]){
   if([prepared.url isEqual:file]){player=prepared;prepared=nil;}
 }
 if(!player)player=[[AVAudioPlayer alloc] initWithContentsOfURL:file error:nil];
 player.enableRate=YES;player.rate=speed;player.delegate=sink;player.volume=level;player.meteringEnabled=YES;
 return [player prepareToPlay]?player.duration:0;
 }}
JNIEXPORT jdouble JNICALL Java_Audio_cmd(JNIEnv *env,jobject o,jint code,jdouble x){
 @autoreleasepool{
 if(streamPlayer){
  double at=CMTimeGetSeconds(streamPlayer.currentTime);
  if(!isfinite(at))at=0;
  switch(code){
   case 0:return ended?-1:at;
   case 1:ended=NO;[streamPlayer playImmediatelyAtRate:speed];return 1;
   case 2:[streamPlayer pause];return at;
   case 3:ended=NO;[streamPlayer seekToTime:CMTimeMakeWithSeconds(x,600) toleranceBefore:kCMTimeZero toleranceAfter:kCMTimeZero];return x;
   case 4:level=x;streamPlayer.volume=x;return x;
   case 6:return streamPlayer.rate>0;
   case 7:stopStream();ended=NO;return 0;
   case 8:speed=x;if(streamPlayer.rate>0)streamPlayer.rate=x;return x;
   case 9:case 10:{
    AVAssetTrack *audio=streamPlayer.currentItem.tracks.firstObject.assetTrack;
    CMAudioFormatDescriptionRef desc=(__bridge CMAudioFormatDescriptionRef)audio.formatDescriptions.firstObject;
    const AudioStreamBasicDescription *format=desc?CMAudioFormatDescriptionGetStreamBasicDescription(desc):NULL;
    return !format?0:(code==9?format->mSampleRate:format->mChannelsPerFrame);
   }
   case 12:return streamPlayer.currentItem.status==AVPlayerItemStatusFailed?-1:1;
   default:return 0;
  }
 }
 if(code==12)return 0;
 if(code==11)return engine&&!equalizer.bypass;
 if(engine){
  switch(code){
   case 0:return started&&finished==generation?-1:readPosition();
   case 1:
    if(finished==generation)cue(0);
    if(runGraph())return 1;
    player.currentTime=cursor;detachGraph();break;
   case 2:[sourceNode pause];readPosition();started=NO;[engine pause];return cursor;
   case 3:cue(x);return cursor;
   case 4:engine.mainMixerNode.outputVolume=x;break;
   case 5:return started?rms:0;
   case 6:return started;
   case 7:detachGraph();break;
   case 8:pitch.rate=x;break;
  }
 }
 switch(code){
 case 1:ended=NO;return [player play]?1:0;
 case 2:[player pause];break;
 case 3:ended=NO;player.currentTime=x;break;
 case 4:level=x;player.volume=level;break;
 case 5:[player updateMeters];return player.playing?pow(10,[player averagePowerForChannel:0]/20):0;
 case 6:return player.playing;
 case 8:speed=x;player.rate=speed;return player.rate;
 case 9:return player.format.sampleRate;
 case 10:return player.numberOfChannels;
 case 7:[player stop];player=nil;ended=NO;break;
 }
 return ended?-1:player.currentTime;
 }}
JNIEXPORT jbyteArray JNICALL Java_Audio_meta(JNIEnv *env,jobject o,jstring s){
 @autoreleasepool{
 AVURLAsset *a=[AVURLAsset URLAssetWithURL:url(env,s) options:nil];
 NSMutableDictionary *d=[NSMutableDictionary dictionary];
 double sec=CMTimeGetSeconds(a.duration);
 if(isfinite(sec)) d[@"seconds"]=@(sec);
 for(AVMetadataItem *item in a.commonMetadata){
  NSString *k=item.commonKey;
  if([k isEqual:@"artwork"] && item.dataValue.length && item.dataValue.length<20000000){
   CGImageSourceRef src=CGImageSourceCreateWithData((__bridge CFDataRef)item.dataValue,NULL);
   if(!src)continue;
   NSDictionary *opts=@{(__bridge NSString*)kCGImageSourceCreateThumbnailFromImageAlways:@YES,(__bridge NSString*)kCGImageSourceThumbnailMaxPixelSize:@900};
   CGImageRef im=CGImageSourceCreateThumbnailAtIndex(src,0,(__bridge CFDictionaryRef)opts);
   if(im){
    NSBitmapImageRep *r=[[NSBitmapImageRep alloc]initWithCGImage:im];
    d[@"art"]=[[r representationUsingType:NSBitmapImageFileTypeJPEG properties:@{NSImageCompressionFactor:@0.93}] base64EncodedStringWithOptions:0];
    CGImageRelease(im);
   }
   CFRelease(src);
  }else if(( [k isEqual:@"title"]||[k isEqual:@"artist"]||[k isEqual:@"albumName"]) && item.stringValue.length)d[k]=item.stringValue;
 }
 NSData *data=[NSJSONSerialization dataWithJSONObject:d options:0 error:nil];
 jbyteArray out=(*env)->NewByteArray(env,(jsize)data.length);
 (*env)->SetByteArrayRegion(env,out,0,(jsize)data.length,data.bytes);
 return out;
 }}

// Local, silent artwork only. Access is serialized by the Java caller.
static AVAssetImageGenerator *frames;
static NSURL *lastMovie;
static double duration;
JNIEXPORT jbyteArray JNICALL Java_Audio_frame(JNIEnv *env,jobject o,jstring s,jdouble seconds){
 @autoreleasepool{
 if(!s){frames=nil;lastMovie=nil;return NULL;}
 NSURL *file=url(env,s);
 if(![file isEqual:lastMovie]){
  lastMovie=file;frames=nil;
  AVURLAsset *asset=[AVURLAsset URLAssetWithURL:file options:nil];
  duration=CMTimeGetSeconds(asset.duration);
  if(!isfinite(duration)||duration<=0||![asset tracksWithMediaType:AVMediaTypeVideo].count)return NULL;
  frames=[[AVAssetImageGenerator alloc] initWithAsset:asset];
  frames.appliesPreferredTrackTransform=YES;
  frames.maximumSize=CGSizeMake(960,960);
  frames.requestedTimeToleranceBefore=CMTimeMake(1,30);
  frames.requestedTimeToleranceAfter=CMTimeMake(1,30);
 }
 if(!frames)return NULL;
 CGImageRef im=[frames copyCGImageAtTime:CMTimeMakeWithSeconds(fmod(seconds,duration),600) actualTime:NULL error:nil];
 if(!im)return NULL;
 const int n=576;
 double w=CGImageGetWidth(im),h=CGImageGetHeight(im),scale=n/MIN(w,h);
 CGColorSpaceRef color=CGColorSpaceCreateDeviceRGB();
 CGContextRef c=CGBitmapContextCreate(NULL,n,n,8,n*4,color,kCGImageAlphaPremultipliedFirst|kCGBitmapByteOrder32Little);
 CGColorSpaceRelease(color);
 if(!c){CGImageRelease(im);return NULL;}
 CGContextDrawImage(c,CGRectMake((n-w*scale)/2,(n-h*scale)/2,w*scale,h*scale),im);
 CGImageRelease(im);
 jbyteArray out=(*env)->NewByteArray(env,n*n*4);
 if(out)(*env)->SetByteArrayRegion(env,out,0,n*n*4,CGBitmapContextGetData(c));
 CGContextRelease(c);
 return out;
 }}

#import <MediaPlayer/MediaPlayer.h>
#import <stdatomic.h>
static _Atomic int pendingAction;
static _Atomic long long seekMilliseconds;
static NSMutableArray *remoteTargets;
static NSString *stringValue(JNIEnv *env,jstring s) {
 const jchar *bytes=(*env)->GetStringChars(env,s,NULL);
 NSString *value=[[NSString alloc] initWithCharacters:bytes length:(*env)->GetStringLength(env,s)];
 (*env)->ReleaseStringChars(env,s,bytes);
 return value;
}
JNIEXPORT jint JNICALL Java_Audio_remote(JNIEnv *env,jobject o){
 int action=atomic_exchange(&pendingAction,0);
 if(action==6)return (int)MIN(2147483600LL,atomic_load(&seekMilliseconds))+10;
 return action;
}
JNIEXPORT void JNICALL Java_Audio_now(JNIEnv *env,jobject o,jstring title,jstring artist,jdouble elapsed,jdouble length,jdouble rate,jstring artwork){
 @autoreleasepool{
 NSString *artPath=artwork?stringValue(env,artwork):nil;
 NSString *name=title?stringValue(env,title):nil;
 NSString *by=artist?stringValue(env,artist):@"";
 dispatch_async(dispatch_get_main_queue(),^{
  if(!name&&!remoteTargets)return;
  MPNowPlayingInfoCenter *center=MPNowPlayingInfoCenter.defaultCenter;
  MPRemoteCommandCenter *r=MPRemoteCommandCenter.sharedCommandCenter;
  NSArray<MPRemoteCommand *> *cmds=@[r.playCommand,r.pauseCommand,r.togglePlayPauseCommand,r.nextTrackCommand,r.previousTrackCommand,r.changePlaybackPositionCommand];
  if(!name){
   for(NSUInteger i=0;i<remoteTargets.count;i++) [cmds[i] removeTarget:remoteTargets[i]];
   remoteTargets=nil;center.nowPlayingInfo=nil;center.playbackState=MPNowPlayingPlaybackStateStopped;
   atomic_store(&pendingAction,0);
   return;
  }
  if(!remoteTargets){
   remoteTargets=[NSMutableArray new];
   for(NSUInteger i=0;i<cmds.count;i++){
    cmds[i].enabled=YES;
    id target=[cmds[i] addTargetWithHandler:^MPRemoteCommandHandlerStatus(MPRemoteCommandEvent *ev){
     if(i==5)atomic_store(&seekMilliseconds,(long long)(1000*((MPChangePlaybackPositionCommandEvent*)ev).positionTime));
     atomic_store(&pendingAction,(int)i+1);
     return MPRemoteCommandHandlerStatusSuccess;
    }];
    [remoteTargets addObject:target];
   }
  }
  NSMutableDictionary *info=[@{MPMediaItemPropertyTitle:name,MPMediaItemPropertyArtist:by,MPMediaItemPropertyPlaybackDuration:@(length),MPNowPlayingInfoPropertyElapsedPlaybackTime:@(elapsed),MPNowPlayingInfoPropertyPlaybackRate:@(rate)} mutableCopy];
  if(artPath){
   NSImage *image=[[NSImage alloc] initByReferencingFile:artPath];
   if(image)info[MPMediaItemPropertyArtwork]=[[MPMediaItemArtwork alloc] initWithBoundsSize:NSMakeSize(512,512) requestHandler:^NSImage *(CGSize requestedSize){return image;}];
  }
  center.nowPlayingInfo=info;
  center.playbackState=rate>0?MPNowPlayingPlaybackStatePlaying:MPNowPlayingPlaybackStatePaused;
 });
 }}

// Decode and orient local artwork at presentation size, including WebP and HEIC.
JNIEXPORT jbyteArray JNICALL Java_Audio_cover(JNIEnv *env,jobject o,jstring s,jint edge){
 @autoreleasepool{
 if(edge<=0||edge>2048)return NULL;
 CGImageSourceRef src=CGImageSourceCreateWithURL((__bridge CFURLRef)url(env,s),NULL);
 if(!src)return NULL;
 NSDictionary *opts=@{(__bridge NSString*)kCGImageSourceCreateThumbnailFromImageAlways:@YES,
  (__bridge NSString*)kCGImageSourceCreateThumbnailWithTransform:@YES,
  (__bridge NSString*)kCGImageSourceThumbnailMaxPixelSize:@(edge)};
 CGImageRef img=CGImageSourceCreateThumbnailAtIndex(src,0,(__bridge CFDictionaryRef)opts);
 CFRelease(src);
 if(!img)return NULL;
 NSBitmapImageRep *rep=[[NSBitmapImageRep alloc]initWithCGImage:img];
 CGImageRelease(img);
 NSData *data=[rep representationUsingType:NSBitmapImageFileTypePNG properties:@{}];
 if(!data.length)return NULL;
 jbyteArray result=(*env)->NewByteArray(env,(jsize)data.length);
 if(result)(*env)->SetByteArrayRegion(env,result,0,(jsize)data.length,data.bytes);
 return result;
 }}

#import <AVKit/AVKit.h>
static NSWindow *videoWindow;
static id windowObserver;
JNIEXPORT void JNICALL Java_Audio_video(JNIEnv *env,jobject o,jstring s){
 const char *bytes=(*env)->GetStringUTFChars(env,s,NULL);
 NSString *uri=[NSString stringWithUTF8String:bytes];
 (*env)->ReleaseStringUTFChars(env,s,bytes);
 dispatch_async(dispatch_get_main_queue(), ^{
  [videoWindow close];
  AVPlayerView *view=[[AVPlayerView alloc]initWithFrame:NSMakeRect(0,0,864,486)];
  view.player=[AVPlayer playerWithURL:[NSURL URLWithString:uri]];
  view.player.volume=level;
  view.controlsStyle=AVPlayerViewControlsStyleFloating;
  videoWindow=[[NSWindow alloc]initWithContentRect:view.frame styleMask:(NSWindowStyleMaskTitled|NSWindowStyleMaskClosable|NSWindowStyleMaskResizable|NSWindowStyleMaskMiniaturizable) backing:NSBackingStoreBuffered defer:NO];
  videoWindow.releasedWhenClosed=NO;
  videoWindow.contentView=view;
  videoWindow.title=@"Current Music · MV";
  videoWindow.aspectRatio=NSMakeSize(16,9);
  [videoWindow center];
  windowObserver=[[NSNotificationCenter defaultCenter] addObserverForName:NSWindowWillCloseNotification object:videoWindow queue:nil usingBlock:^(NSNotification *n){
   [view.player pause];view.player=nil;
   [[NSNotificationCenter defaultCenter]removeObserver:windowObserver];windowObserver=nil;videoWindow=nil;
  }];
  [videoWindow makeKeyAndOrderFront:nil];
  [view.player play];
 });
}

JNIEXPORT jboolean JNICALL Java_Audio_decodable(JNIEnv *env,jobject o,jstring s){
 @autoreleasepool{
  AVAudioPlayer *candidate=[[AVAudioPlayer alloc] initWithContentsOfURL:url(env,s) error:nil];
  candidate.enableRate=YES;
  if(!candidate || candidate.duration<=0 || ![candidate prepareToPlay])return NO;
  @synchronized([Sink class]){prepared=candidate;}
  return YES;
 }
}

#include "Mv.inc"

JNIEXPORT void JNICALL Java_Audio_lockLyrics(JNIEnv *env,jobject o,jboolean locked){
 dispatch_async(dispatch_get_main_queue(),^{
  for(NSWindow *window in NSApp.windows){
   if(![window.title isEqualToString:@"流声 · 桌面歌词"])continue;
   window.hasShadow=NO;
   window.ignoresMouseEvents=locked;
   window.collectionBehavior=NSWindowCollectionBehaviorCanJoinAllSpaces|NSWindowCollectionBehaviorFullScreenAuxiliary;
  }
 });
}
