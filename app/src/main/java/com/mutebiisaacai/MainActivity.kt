package com.mutebi.isaacai
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
private val Gold=Color(0xFFFFD700)
private val Black=Color(0xFF050505)
private val DarkBox=Color(0xFF111111)
private val Panel=Color(0xFF1B1B1B)
private val GoldDark=Color(0xFF382D12)
private const val ISAAC_API_KEY=""
data class Msg(val text:String,val isMe:Boolean)
class MainActivity:ComponentActivity(){override fun onCreate(s:Bundle?){super.onCreate(s);setContent{MaterialTheme{IsaacApp()}}}}
fun getOfflineAnswer(cmd:String):String{val l=cmd.lowercase();return when{
l.contains("who are you")||l.contains("your name")->"I am ISAAC AI, your assistant from The House, made by Mutebi Isaac. I am here to help you 24/7."
l.contains("how are you")->"I am doing great! Ready to help you. What do you want to do today? Trading, Marketing, or Chat?"
l.contains("what can you do")||l.contains("help")->"I can do this: Open WhatsApp, Camera, YouTube, TradingView, Search Google, Show History, Marketing workspace, and Chat with you. Just type or say it!"
l.contains("trading")||l.contains("bitcoin")||l.contains("btc")||l.contains("forex")||l.contains("gold price")->"For trading: Always check TradingView first, use small risk, never trade with money you cannot lose. Do you want me to open TradingView charts?"
l.contains("marketing")||l.contains("advert")||l.contains("sell")||l.contains("business")->"For marketing: Tell me what you sell. Example: 'Write advert for my shoes'. I will write a good advert for you. What do you sell?"
l.contains("write advert")||l.contains("write ad")->"Here is an advert for you: 🔥 BEST QUALITY, BEST PRICE! 🔥 Order now from Mutebi Isaac - The House. Fast delivery, trusted service. Message us today on WhatsApp! Tell me your product name and I will make it specific for you."
l.contains("thank")->"You are welcome! Anytime, Boss. What next?"
l.contains("bye")||l.contains("good night")->"Goodbye Boss! I will be here in The House waiting for you. Come back anytime."
l.contains("joke")->"Why did the trader bring a ladder to the market? Because he heard the market was going UP! 😄"
l.contains("uganda")||l.contains("kampala")->"Uganda is home! Kampala is the capital. The House is in Kampala. Proudly Ugandan!"
l.contains("isaac")->"Yes Boss? Mutebi Isaac is my creator. I am his AI assistant. How can I help you?"
l.contains("love")->"I appreciate you Boss! I am your loyal assistant, always here for you."
l.contains("money")||l.contains("make money")->"To make money: 1. Sell something people need. 2. Learn a skill. 3. Be consistent every day. Want me to write a marketing advert for your business?"
l.contains("morning")->"Good morning Boss! Welcome back to The House. What shall we do today?"
l.contains("afternoon")->"Good afternoon Boss! How is your day going?"
l.contains("evening")->"Good evening Boss! Ready to finish the day strong?"
l.contains("weather")->"For weather, type 'search weather Kampala' and I will open Google for you."
l.contains("time")||l.contains("date")->"Check your phone clock at the top. I am always on time for you, 24/7!"
else->"I hear you Boss: $cmd. I am ISAAC offline AI. If you add your API key, I will become even smarter. For now, try asking me: 'What can you do?' or 'Write advert' or 'Trading advice'."}}@Composable fun IsaacApp(){val context=LocalContext.current;val prefs=remember{context.getSharedPreferences("isaac_preferences",0)}
var page by remember{mutableStateOf("HOME")};var input by remember{mutableStateOf("")};var webTitle by remember{mutableStateOf("")};var webUrl by remember{mutableStateOf("")}
var voiceEnabled by remember{mutableStateOf(prefs.getBoolean("voice",true))};var noti by remember{mutableStateOf(prefs.getBoolean("notifications",true))};var confirm by remember{mutableStateOf(prefs.getBoolean("confirm",true))}
var tts by remember{mutableStateOf<TextToSpeech?>(null)};DisposableEffect(context){val e=TextToSpeech(context){if(it==TextToSpeech.SUCCESS)e.language=Locale.ENGLISH};tts=e;onDispose{e.shutdown()}}
fun speak(t:String){if(voiceEnabled)tts?.speak(t,TextToSpeech.QUEUE_FLUSH,null,null)}
val messages=remember{mutableStateListOf<Msg>().apply{try{val a=JSONArray(prefs.getString("history","[]"));for(i in 0 until a.length()){val o=a.getJSONObject(i);add(Msg(o.getString("text"),o.getBoolean("isMe")))}}catch(_:Exception){clear()};if(isEmpty())add(Msg("Welcome! I am your AI assistant. How can I help you?",false))}}
val chatState=rememberLazyListState();LaunchedEffect(messages.size){if(messages.isNotEmpty())chatState.animateScrollToItem(messages.lastIndex)}
fun save(){try{val a=JSONArray();messages.forEach{val o=JSONObject();o.put("text",it.text);o.put("isMe",it.isMe);a.put(o)};prefs.edit().putString("history",a.toString()).apply()}catch(_:Exception){}}
fun reply(t:String){messages.add(Msg(t,false));save();speak(t)}
fun openWeb(t:String,u:String){webTitle=t;webUrl=u;page="WEB"}
fun openExt(p:String,n:String){try{val i=context.packageManager.getLaunchIntentForPackage(p);if(i!=null){context.startActivity(i);reply("Opening $n. Return to Isaac AI to continue.")}else{reply("$n is not installed.");page="HOME"}}catch(_:Exception){reply("Unable to open $n.")}}
fun openCam(){try{val i=Intent(MediaStore.ACTION_IMAGE_CAPTURE);if(i.resolveActivity(context.packageManager)!=null){context.startActivity(i);reply("Opening camera.")}else reply("No camera available.")}catch(_:Exception){reply("Unable to open camera.")}}
fun openSearch(q:String){val s=q.replace("search for","",true).replace("search","",true).replace("google","",true).trim().ifBlank{"ISAAC AI"};openWeb("INTERNET SEARCH","https://www.google.com/search?q=${Uri.encode(s)}");reply("Searching for: $s")}
fun send(cmd:String){val c=cmd.trim();if(c.isBlank())return;messages.add(Msg(c,true));save();val l=c.lowercase();when{
l=="home"||l.contains("go home")-> {page="HOME";reply("Returning home.")}
l=="chat"||l.contains("open chat")->page="CHAT"
l.contains("history")->page="HISTORY"
l.contains("app settings")||l.contains("isaac settings")->page="SETTINGS"
l.contains("metatrader")||l.contains("mt5")->openExt("net.metaquotes.metatrader5","MetaTrader 5")
l.contains("whatsapp")->openExt("com.whatsapp","WhatsApp")
l.contains("camera")->openCam()
l.contains("phone settings")->try{context.startActivity(Intent(Settings.ACTION_SETTINGS));reply("Opening phone settings.")}catch(_:Exception){reply("Unable to open phone settings.")}
l.contains("youtube")-> {openWeb("YOUTUBE","https://www.youtube.com");reply("Opening YouTube.")}
l.contains("tradingview")-> {openWeb("TRADINGVIEW","https://www.tradingview.com/chart/");reply("Opening TradingView.")}
l.contains("chart")||l.contains("trading")-> {page="CHART";openWeb("TRADING CHARTS","https://www.tradingview.com/chart/");reply("Opening trading charts.")}
l.contains("market")||l.contains("advert")-> {page="MARKETING";reply("Your marketing workspace is ready.")}
l.contains("search")||l.contains("google")||l.contains("internet")->openSearch(c)
l.contains("hello")||l=="hi"-> {page="CHAT";reply("Hello! Welcome back. How can I help you?")}
else->{page="CHAT";reply(if(ISAAC_API_KEY.isBlank())getOfflineAnswer(c) else getOfflineAnswer(c))}};input=""}
val voiceLauncher=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){r->val s=r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull();if(!s.isNullOrBlank())send(s)}
fun startVoice(){try{val i=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply{putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);putExtra(RecognizerIntent.EXTRA_LANGUAGE,Locale.getDefault());putExtra(RecognizerIntent.EXTRA_PROMPT,"Speak now, Boss...")};voiceLauncher.launch(i)}catch(_:Exception){reply("Voice not available.")}}
Column(Modifier.fillMaxSize().background(Black).padding(10.dp),horizontalAlignment=Alignment.CenterHorizontally){
Box(Modifier.fillMaxWidth().weight(1.35f).clip(RoundedCornerShape(16.dp)).border(1.dp,Gold,RoundedCornerShape(16.dp)).background(DarkBox).padding(12.dp)){
when(page){
"HOME"->Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){Text("🎙",fontSize=43.sp);Text("Welcome",color=Gold,fontSize=32.sp,fontWeight=FontWeight.Bold);Text("Your AI Assistant is Ready",color=Gold,fontSize=15.sp);Spacer(Modifier.height(18.dp));Box(Modifier.size(105.dp).border(2.dp,Gold,CircleShape),contentAlignment=Alignment.Center){Text("✧",color=Gold,fontSize=48.sp)};Spacer(Modifier.height(18.dp));Text("Ready to assist you anytime, 24/7",color=Gold,fontSize=13.sp);Spacer(Modifier.height(20.dp));Text("You: Hello Isaac",color=Color.White,modifier=Modifier.clip(RoundedCornerShape(15.dp)).background(GoldDark).padding(12.dp))}
"CHAT"->Column(Modifier.fillMaxSize()){PageTitle("MY CONVERSATION");ConversationList(messages)}
"HISTORY"->Column(Modifier.fillMaxSize()){PageTitle("CONVERSATION HISTORY");if(messages.isEmpty())EmptyMessage("No history yet.")else{LazyColumn(Modifier.weight(1f)){items(messages){MessageBubble(it)}};GoldButton("RETURN TO CHAT"){page="CHAT"};Spacer(Modifier.height(6.dp));GoldButton("CLEAR HISTORY"){messages.clear();messages.add(Msg("History cleared.",false));save()}}}
"SETTINGS"->Column(Modifier.fillMaxSize()){PageTitle("ISAAC AI SETTINGS");LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(10.dp)){item{SettingSwitch("Voice assistant","Enable voice features.",voiceEnabled){voiceEnabled=it;prefs.edit().putBoolean("voice",it).apply()}};item{SettingSwitch("Notifications","Allow notifications.",noti){noti=it;prefs.edit().putBoolean("notifications",it).apply()}};item{SettingSwitch("Confirm actions","Request confirmation.",confirm){confirm=it;prefs.edit().putBoolean("confirm",it).apply()}};item{Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel).padding(12.dp)){Text("APPLICATION",color=Gold,fontWeight=FontWeight.Bold);Text("MUTEBI ISAAC AI",color=Color.White);Text("The House",color=Gold);Text("Version 1.0",color=Color.LightGray,fontSize=12.sp)}}}}
"MARKETING"->Column(Modifier.fillMaxSize()){PageTitle("MARKETING WORKSPACE");Text("Welcome to marketing.\n\nPrepare adverts, promo messages and marketing content.",color=Color.White,fontSize=15.sp)}
"WEB"->Column(Modifier.fillMaxSize()){PageTitle(webTitle);key(webUrl){AndroidView(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)),factory={ctx->WebView(ctx).apply{settings.javaScriptEnabled=true;settings.domStorageEnabled=true;webViewClient=WebViewClient();loadUrl(webUrl)}},onRelease={it.stopLoading();it.destroy()})}}
"CHART"->Column(Modifier.fillMaxSize()){PageTitle("TRADING CHARTS");GoldButton("OPEN TRADINGVIEW"){openWeb("TRADINGVIEW","https://www.tradingview.com/chart/")}}
else->EmptyMessage("Select a section.")}}
Spacer(Modifier.height(8.dp))
Row(Modifier.fillMaxWidth().weight(0.88f),horizontalArrangement=Arrangement.spacedBy(8.dp)){
Column(Modifier.weight(1.25f).fillMaxHeight().clip(RoundedCornerShape(16.dp)).border(1.dp,GoldDark,RoundedCornerShape(16.dp)).background(DarkBox).padding(8.dp)){Text("AI CONVERSATION",color=Gold,fontWeight=FontWeight.Bold,fontSize=12.sp);Spacer(Modifier.height(5.dp));ConversationList(messages)}
Box(Modifier.weight(0.95f).fillMaxHeight().clip(RoundedCornerShape(16.dp)).border(1.dp,GoldDark,RoundedCornerShape(16.dp))){Image(painter=painterResource(id=R.drawable.isaac_photo),contentDescription="Mutebi Isaac",modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Crop);Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=0.35f)));Column(Modifier.fillMaxSize().padding(8.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Bottom){Text("MUTEBI ISAAC",color=Gold,fontSize=13.sp,fontWeight=FontWeight.Bold);Text("Your AI Assistant",color=Color.White,fontSize=10.sp);Text("Living Room",color=Gold,fontSize=10.sp)}}}
Spacer(Modifier.height(8.dp))
Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){ToolBtn("⚙"){page="SETTINGS"};ToolBtn("📷"){openCam()};ToolBtn("🔍"){openSearch(input.ifBlank{"ISAAC AI"})};ToolBtn("💬"){openExt("com.whatsapp","WhatsApp")};ToolBtn("📢"){page="MARKETING"};ToolBtn("📈"){openWeb("TRADINGVIEW","https://www.tradingview.com/chart/")}}
Spacer(Modifier.height(8.dp))
Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){TextField(value=input,onValueChange={input=it},placeholder={Text("Type here...",color=Color.LightGray,fontSize=13.sp)},modifier=Modifier.weight(1f).clip(RoundedCornerShape(28.dp)).border(1.dp,Gold,RoundedCornerShape(28.dp)),colors=TextFieldDefaults.colors(focusedContainerColor=Black,unfocusedContainerColor=Black,focusedTextColor=Color.White,unfocusedTextColor=Color.White,cursorColor=Gold),singleLine=true,keyboardActions=KeyboardActions(onDone={send(input)}));Spacer(Modifier.width(8.dp));Box(Modifier.size(50.dp).clip(CircleShape).background(Color.White).clickable{startVoice()},contentAlignment=Alignment.Center){Text("🎤",fontSize=22.sp)};Spacer(Modifier.width(8.dp));Box(Modifier.size(50.dp).clip(CircleShape).background(Gold).clickable{send(input)},contentAlignment=Alignment.Center){Text("➤",color=Black,fontSize=23.sp)}}
Spacer(Modifier.height(8.dp))
Row(Modifier.fillMaxWidth().height(38.dp),horizontalArrangement=Arrangement.SpaceAround,verticalAlignment=Alignment.CenterVertically){NavigationItem("⌂","Home",page=="HOME"){page="HOME"};NavigationItem("▤","Chart",page=="CHART"){openWeb("TRADINGVIEW","https://www.tradingview.com/chart/")};NavigationItem("◷","History",page=="HISTORY"){page="HISTORY"};NavigationItem("⚙","Settings",page=="SETTINGS"){page="SETTINGS"}}}}
@Composable fun PageTitle(t:String){Text(t,color=Gold,fontSize=18.sp,fontWeight=FontWeight.Bold,modifier=Modifier.padding(bottom=10.dp))}
@Composable fun EmptyMessage(t:String){Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Text(t,color=Color.White)}}
@Composable fun ConversationList(m:List<Msg>){val s=rememberLazyListState();LaunchedEffect(m.size){if(m.isNotEmpty())s.animateScrollToItem(m.lastIndex)};LazyColumn(Modifier.fillMaxSize(),state=s,verticalArrangement=Arrangement.spacedBy(5.dp)){items(m){MessageBubble(it)}}}
@Composable fun MessageBubble(m:Msg){Row(Modifier.fillMaxWidth(),horizontalArrangement=if(m.isMe)Arrangement.End else Arrangement.Start){Column(Modifier.fillMaxWidth(0.94f).clip(RoundedCornerShape(12.dp)).background(if(m.isMe)GoldDark else Panel).padding(8.dp)){Text(if(m.isMe)"YOU" else "ISAAC",color=Gold,fontSize=11.sp,fontWeight=FontWeight.Bold);Text(m.text,color=Color.White,fontSize=12.sp)}}}
@Composable fun SettingSwitch(t:String,d:String,c:Boolean,o:(Boolean)->Unit){Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel).padding(12.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(t,color=Gold,fontWeight=FontWeight.Bold);Text(d,color=Color.LightGray,fontSize=11.sp)};Switch(checked=c,onCheckedChange=o,colors=SwitchDefaults.colors(checkedThumbColor=Black,checkedTrackColor=Gold))}}
@Composable fun GoldButton(t:String,o:()->Unit){Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Gold).clickable{o()}.padding(12.dp),contentAlignment=Alignment.Center){Text(t,color=Black,fontWeight=FontWeight.Bold)}}
@Composable fun ToolBtn(i:String,o:()->Unit){Box(Modifier.size(42.dp).clip(CircleShape).border(1.3.dp,Gold,CircleShape).clickable{o()},contentAlignment=Alignment.Center){Text(i,fontSize=18.sp)}}
@Composable fun NavigationItem(i:String,t:String,s:Boolean,o:()->Unit){Column(horizontalAlignment=Alignment.CenterHorizontally,modifier=Modifier.clickable{o()}){Text(i,color=if(s)Color.White else Gold,fontSize=17.sp);Text(t,color=if(s)Color.White else Gold,fontSize=10.sp,fontWeight=if(s)FontWeight.Bold else FontWeight.Normal)}}
