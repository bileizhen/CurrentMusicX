import androidx.compose.runtime.*
import io.github.currencortex.music.core.config.ServerDefaults
import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.auth.*
import io.github.currencortex.music.data.profile.*
import kotlinx.coroutines.*

class Community(scope:CoroutineScope,client:okhttp3.OkHttpClient=ApiClient.defaultHttpClient()){
 val logins=LocalSessions()
 var restoring by mutableStateOf(true)
 val accounts=AccountRepository(logins,scope).apply{server=ServerDefaults.URL}
 var user by mutableStateOf<ProfileUser?>(null)
 val api=ApiClient({accounts.server},{accounts.token},accounts::expired,client=client,currentMusicSessionRevision={accounts.sessionRevision.value})
 val auth=AuthRepository(api,accounts,"CurrentMusic Windows",persistAccount={_,_->})
 fun session()=RequestSession(accounts.server,accounts.token)
 val profiles=ProfileRepository(api,session=::session)
 val posts=PostsRepository(api,::session)
 val chat=ChatRepository(api,::session)
 internal val postDraftStore=PostDraftStore(scope, support.toPath().resolve("PostDrafts"))
 internal val commentBlocks=CommentBlocksRepository(api,::session){accounts.state.value.account?.id}
}
