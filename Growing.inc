// Feed AVFoundation directly from the single, validated CDN download.
// Never expose the signed URL to another transport or open a listening port.
#import <sys/stat.h>
#import <fcntl.h>
#import <unistd.h>
@interface GrowingAudio : NSObject<AVAssetResourceLoaderDelegate>
@property(nonatomic) int fd;
@property(nonatomic) long long length;
@property(nonatomic,copy) NSString *type;
@property(nonatomic,strong) NSMutableSet *requests;
@property(nonatomic,strong) dispatch_queue_t queue;
@property(nonatomic) BOOL scheduled;
@end
@implementation GrowingAudio
-(instancetype)init {
 if((self=[super init])){_fd=-1;_requests=[NSMutableSet new];_queue=dispatch_queue_create("cmx.audio.loader",DISPATCH_QUEUE_SERIAL);}
 return self;
}
-(void)dealloc {if(_fd>=0)close(_fd);}
-(void)pump {
 struct stat st;
 if(fstat(_fd,&st)!=0)return;
 for(AVAssetResourceLoadingRequest *r in _requests.allObjects){
  if(r.cancelled||r.finished){[_requests removeObject:r];continue;}
  AVAssetResourceLoadingContentInformationRequest *info=r.contentInformationRequest;
  if(info){
   info.contentType=_type;info.contentLength=_length;info.byteRangeAccessSupported=YES;
   [r finishLoading];[_requests removeObject:r];continue;
  }
  AVAssetResourceLoadingDataRequest *d=r.dataRequest;
  long long end=d.requestsAllDataToEndOfResource?_length:MIN(_length,d.requestedOffset+d.requestedLength);
  long long start=MAX(d.currentOffset,d.requestedOffset);
  while(start<MIN(st.st_size,end)){
   size_t count=(size_t)MIN(262144,MIN(st.st_size,end)-start);
   NSMutableData *chunk=[NSMutableData dataWithLength:count];
   ssize_t n=pread(_fd,chunk.mutableBytes,count,start);
   if(n<=0)break;
   chunk.length=n;[d respondWithData:chunk];start+=n;
  }
  if(start>=end){[r finishLoading];[_requests removeObject:r];}
 }
 if(_requests.count&&!_scheduled){
  _scheduled=YES;
  __weak GrowingAudio *weak=self;
  dispatch_after(dispatch_time(DISPATCH_TIME_NOW,35*NSEC_PER_MSEC),_queue,^{
   GrowingAudio *feed=weak;feed.scheduled=NO;[feed pump];
  });
 }
}
-(BOOL)resourceLoader:(AVAssetResourceLoader*)loader shouldWaitForLoadingOfRequestedResource:(AVAssetResourceLoadingRequest*)request {
 [_requests addObject:request];[self pump];return YES;
}
-(void)resourceLoader:(AVAssetResourceLoader*)loader didCancelLoadingRequest:(AVAssetResourceLoadingRequest*)request {[_requests removeObject:request];}
@end
static AVPlayer *streamPlayer;
static GrowingAudio *feed;
static id streamEnd;
static void stopStream(void){
 if(streamEnd)[[NSNotificationCenter defaultCenter] removeObserver:streamEnd];
 streamEnd=nil;[streamPlayer pause];[streamPlayer replaceCurrentItemWithPlayerItem:nil];
 streamPlayer=nil;feed=nil;
}
JNIEXPORT jboolean JNICALL Java_Audio_stream(JNIEnv *env,jobject o,jstring path,jlong length){
 @autoreleasepool{
 NSURL *file=url(env,path);
 GrowingAudio *source=[GrowingAudio new];
 source.fd=open(file.fileSystemRepresentation,O_RDONLY);
 if(source.fd<0)return NO;
 source.length=length;
 source.type=[file.pathExtension isEqualToString:@"mp3"]?@"public.mp3":([file.pathExtension isEqualToString:@"flac"]?@"org.xiph.flac":@"public.mpeg-4-audio");
 AVURLAsset *asset=[AVURLAsset URLAssetWithURL:[NSURL URLWithString:[@"cmx-buffer://audio/song." stringByAppendingString:file.pathExtension]] options:nil];
 [asset.resourceLoader setDelegate:source queue:source.queue];
 AVPlayerItem *item=[AVPlayerItem playerItemWithAsset:asset];
 item.preferredForwardBufferDuration=1.5;
 stopStream();detachGraph();[player stop];player=nil;ended=NO;
 feed=source;streamPlayer=[AVPlayer playerWithPlayerItem:item];
 streamPlayer.automaticallyWaitsToMinimizeStalling=NO;streamPlayer.volume=level;
 streamEnd=[[NSNotificationCenter defaultCenter] addObserverForName:AVPlayerItemDidPlayToEndTimeNotification object:item queue:nil usingBlock:^(NSNotification *note){
  if(note.object==streamPlayer.currentItem)ended=YES;
 }];
 return YES;
 }}
