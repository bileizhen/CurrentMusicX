#import <stdatomic.h>
// AVAudioPlayer stays on standby at the original format for unsupported files.
static AVAudioEngine *engine;
static AVAudioFile *track;
static AVAudioPlayerNode *sourceNode;
static AVAudioUnitTimePitch *pitch;
static AVAudioUnitEQ *equalizer;
static AVAudioFramePosition baseFrame;
static _Atomic int generation, finished;
static _Atomic float rms;
static BOOL started;
static double cursor;
static double readPosition(void) {
 if(!started)return cursor;
 AVAudioTime *render=sourceNode.lastRenderTime;
 AVAudioTime *time=render?[sourceNode playerTimeForNodeTime:render]:nil;
 if(time&&time.sampleTime>=0)cursor=MIN(player.duration,baseFrame/track.processingFormat.sampleRate+time.sampleTime/time.sampleRate);
 return cursor;
}
static void detachGraph(void){
 ++generation;started=NO;
 [sourceNode stop];[engine stop];
 engine=nil;sourceNode=nil;track=nil;equalizer=nil;pitch=nil;
 rms=0;cursor=0;
}
static void cue(double seconds){
 int token=++generation;
 [sourceNode stop];rms=0;
 cursor=MAX(0,MIN(seconds,player.duration));
 baseFrame=MIN(track.length,llround(cursor*track.processingFormat.sampleRate));
 AVAudioFramePosition count=track.length-baseFrame;
 if(count<=0){finished=token;return;}
 [sourceNode scheduleSegment:track startingFrame:baseFrame frameCount:(AVAudioFrameCount)count atTime:nil completionCallbackType:AVAudioPlayerNodeCompletionDataPlayedBack completionHandler:^(AVAudioPlayerNodeCompletionCallbackType type){
  if(generation==token)finished=token;
 }];
 if(started)[sourceNode play];
}
static BOOL runGraph(void){
 if(!engine.running&&![engine startAndReturnError:nil])return NO;
 [sourceNode play];started=YES;return YES;
}
static BOOL attachGraph(void){
 track=[[AVAudioFile alloc]initForReading:player.url error:nil];
 AVAudioFormat *format=track.processingFormat;
 if(!track||track.length<=0||track.length>UINT32_MAX||format.channelCount>2||format.sampleRate<8000){track=nil;return NO;}
 engine=[AVAudioEngine new];sourceNode=[AVAudioPlayerNode new];
 pitch=[AVAudioUnitTimePitch new];pitch.rate=speed;
 equalizer=[[AVAudioUnitEQ alloc]initWithNumberOfBands:5];
 [engine attachNode:sourceNode];[engine attachNode:pitch];[engine attachNode:equalizer];
 [engine connect:sourceNode to:pitch format:format];
 [engine connect:pitch to:equalizer format:format];
 [engine connect:equalizer to:engine.mainMixerNode format:format];
 engine.mainMixerNode.outputVolume=level;
 [equalizer installTapOnBus:0 bufferSize:1024 format:format block:^(AVAudioPCMBuffer *buf,AVAudioTime *when){
  const float *p=buf.floatChannelData?buf.floatChannelData[0]:NULL;
  if(p&&buf.frameLength){double power=0;for(unsigned i=0;i<buf.frameLength;i++)power+=p[i]*p[i];rms=sqrt(power/buf.frameLength);}
 }];
 [engine prepare];
 return YES;
}
JNIEXPORT jboolean JNICALL Java_Audio_eq(JNIEnv *env,jobject o,jboolean enabled,jintArray values){
 @autoreleasepool{
 if(!player||(!enabled&&!engine))return YES;
 if((*env)->GetArrayLength(env,values)!=5)return NO;
 jint gains[5];(*env)->GetIntArrayRegion(env,values,0,5,gains);
 BOOL fresh=!engine;
 BOOL resume=player.playing;
 if(fresh&& !attachGraph())return NO;
 const float hz[]={60,230,910,3600,14000};
 for(int i=0;i<5;i++){
  AVAudioUnitEQFilterParameters *b=equalizer.bands[i];
  if(fresh){b.filterType=AVAudioUnitEQFilterTypeParametric;b.frequency=MIN(hz[i],track.processingFormat.sampleRate*.46);b.bandwidth=1.7;}
  b.gain=MAX(-12,MIN(12,gains[i]/100.f));
  b.bypass=hz[i]>=track.processingFormat.sampleRate*.48;
 }
 equalizer.bypass=!enabled;
 if(fresh){
  if(resume)[player pause];
  cue(player.currentTime);
  if(resume&&!runGraph()){detachGraph();[player play];return NO;}
 }
 return YES;
 }}
