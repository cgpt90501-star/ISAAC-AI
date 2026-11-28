package com.mutebi.isaacai
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
val Gold=Color(0xFFE5BD69);val GoldB=Color(0xFFFFD875);val Black=Color(0xFF050505);val Panel=Color(0xFF101010);val Panel2=Color(0xFF19170F);val Muted=Color(0xFFB9A77F)
class MainActivity:ComponentActivity(){override fun onCreate(s:Bundle?){super.onCreate(s);window.statusBarColor=android.graphics.Color.BLACK;window.navigationBarColor=android.graphics.Color.BLACK;setContent{MaterialTheme(colorScheme=darkColorScheme(primary=Gold,background=Black,surface=Panel,onPrimary=Black,onBackground=Color.White,onSurface=Color.White)){App()}}}}
data class Msg(val u:Boolean,val t:String)
fun reply(t:String):String{val l=t.lowercase();return when{ "hello" in l||"hi" in l->"Hello! I am Mutebi Isaac AI. It is good to hear from you. How can I help?";"luganda" in l||"oli otya" in l->"Gyendi! Nnyamba ntya leero?";"time" in l->"I can help with time tasks once services are connected.";else->"I received: \"$t\". Connect to AI backend for smart answers."}}
@Composable fun App(){
 val kc=LocalSoftwareKeyboardController.current;var msg by remember{mutableStateOf("")};var tab by remember{mutableStateOf("Home")}
 val list=remember{mutableStateListOf(Msg(false,"Welcome! I am your AI assistant created by Mutebi Isaac. How can I help you?"))}
 fun send(){val o=msg.trim();if(o.isEmpty())return;list.add(Msg(true,o));msg="";kc?.hide();list.add(Msg(false,reply(o)))}
 Column(Modifier.fillMaxSize().background(Black).padding(12.dp,10.dp,12.dp,8.dp)){
  Work(tab,Modifier.weight(1f))
  Row(Modifier.fillMaxWidth().height(190.dp),Arrangement.spacedBy(10.dp)){
   Conv(list,Modifier.weight(1f).fillMaxHeight());Living(Modifier.weight(1f).fillMaxHeight())}
  Spacer(Modifier.height(10.dp))
  Short{ n->list.add(Msg(false,"$n shortcut selected."))};Spacer(Modifier.height(10.dp))
  Row(Modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(32.dp)).border(1.5.dp,Gold,RoundedCornerShape(32.dp)).background(Color(0xFF080808)).padding(start=16.dp,end=5.dp),verticalAlignment=Alignment.CenterVertically){
   BasicTextField(msg,{msg=it},Modifier.weight(1f),true,TextStyle(Color.White,16.sp),KeyboardOptions(ImeAction.Send),KeyboardActions(onSend={send()}),decorationBox={if(msg.isEmpty())Text("Type here...",color=Muted,fontSize=17.sp);it()})
   GBtn("🎙"){list.add(Msg(false,"Voice is OFF for test. Type for now."))};Spacer(Modifier.width(4.dp));GBtn("➤"){send()}}
  Spacer(Modifier.height(8.dp));Nav(tab){tab=it}
 }
}
@Composable fun Work(tab:String,m:Modifier){
 Column(m.fillMaxWidth().verticalScroll(rememberScrollState()),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
  Spacer(Modifier.height(10.dp));Text("🎙",fontSize=48.sp)
  Text(when(tab){"Home"->"Welcome";"Chart"->"Your Chart";"History"->"Conversation History";else->"Settings"},color=GoldB,fontSize=38.sp,fontWeight=FontWeight.SemiBold,textAlign=TextAlign.Center)
  Text(when(tab){"Home"->"Your AI Assistant is Ready";"Chart"->"Your information and activity";"History"->"Your recent conversations";else->"Personalise Mutebi Isaac AI"},color=Gold,fontSize=15.sp,fontWeight=FontWeight.Medium)
  Spacer(Modifier.height(22.dp));Box(Modifier.size(94.dp).clip(CircleShape).border(1.dp,Gold,CircleShape).background(Panel2),Alignment.Center){Text("✧",color=GoldB,fontSize=48.sp)}
  Spacer(Modifier.height(12.dp));Text(when(tab){"Home"->"Ready to assist you anytime, 24/7";"Chart"->"Chart tools will appear here";"History"->"Your messages remain below";else->"Voice and app preferences"},color=Color(0xFFE6D5AC),fontSize=13.sp,textAlign=TextAlign.Center)
  Spacer(Modifier.height(16.dp))
  if(tab=="Home"){Row(Modifier.fillMaxWidth(),Arrangement.End){Box(Modifier.fillMaxWidth(0.78f).clip(RoundedCornerShape(18.dp,18.dp,18.dp,0.dp)).background(Color(0xFFC49A50)).padding(16.dp,13.dp)){Text("You: Hello Isaac",color=Color.White,fontWeight=FontWeight.Bold,fontSize=16.sp)}}}
  else{Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).border(1.dp,Gold.copy(.6f),RoundedCornerShape(16.dp)).padding(16.dp),Alignment.Center){Text(when(tab){"Chart"->"Chart workspace placeholder";"History"->"Your conversation is shown below";else->"Settings workspace placeholder"},color=Muted,textAlign=TextAlign.Center)}}
  Spacer(Modifier.height(12.dp))
 }
}
@Composable fun Conv(list:List<Msg>,m:Modifier){
 Column(m.clip(RoundedCornerShape(20.dp)).background(Color(0xFF090909)).border(1.dp,Gold.copy(.7f),RoundedCornerShape(20.dp)).padding(10.dp)){
  Text("AI conversation",color=Gold,fontSize=14.sp,fontWeight=FontWeight.Medium);Spacer(Modifier.height(7.dp))
  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),Arrangement.spacedBy(7.dp)){list.takeLast(8).forEach{it->Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(if(it.u)Color(0xFF302719) else Panel2).border(.8.dp,Gold.copy(.55f),RoundedCornerShape(15.dp)).padding(9.dp)){Text(if(it.u)"You:" else "AI:",color=GoldB,fontWeight=FontWeight.Bold,fontSize=12.sp);Text(it.t,color=Color.White,fontSize=12.sp,lineHeight=16.sp)}}}
 }
}
@Composable fun Living(m:Modifier){
 Column(m.clip(RoundedCornerShape(20.dp)).background(Color(0xFF17130E)).border(1.dp,Gold,RoundedCornerShape(20.dp)).padding(10.dp),horizontalAlignment=Alignment.CenterHorizontally){
  Text("Mutebi Isaac",color=GoldB,fontSize=15.sp,fontWeight=FontWeight.Bold,modifier=Modifier.fillMaxWidth());Spacer(Modifier.height(6.dp))
  Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF2B2118)),Alignment.Center){Text("🤵🏿",fontSize=70.sp)}
  Text("Online assistant",color=Color(0xFFB8D9A7),fontSize=11.sp)
 }
}
@Composable fun Short(on:(String)->Unit){
 val s=listOf("👥" to "Contacts","◉" to "WhatsApp","➤" to "Browser","◎" to "Instagram","✎" to "Notes","◈" to "Trading","℗" to "Pinterest")
 Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),Arrangement.SpaceBetween,Alignment.CenterVertically){s.forEach{(a,n)->Box(Modifier.padding(horizontal=3.dp).size(52.dp).clip(CircleShape).background(Black).border(1.5.dp,Gold,CircleShape).clickable{on(n)},Alignment.Center){Text(a,color=GoldB,fontSize=24.sp)}}}
}
@Composable fun GBtn(t:String,on:()->Unit){Box(Modifier.size(44.dp).clip(CircleShape).background(Color(0xFF251D10)).border(1.dp,Gold,CircleShape).clickable{on()},Alignment.Center){Text(t,fontSize=21.sp,color=GoldB)}}
@Composable fun Nav(tab:String,on:(String)->Unit){
 val t=listOf("Home","Chart","History","Settings")
 Row(Modifier.fillMaxWidth().height(48.dp).border(.5.dp,Gold.copy(.4f),RoundedCornerShape(8.dp)),Arrangement.SpaceAround,Alignment.CenterVertically){
  t.forEach{ n->Column(Modifier.weight(1f).fillMaxHeight().clickable{on(n)},Alignment.CenterHorizontally,Arrangement.Center){Text(n,color=if(tab==n)GoldB else Muted,fontSize=14.sp,fontWeight=if(tab==n)FontWeight.Bold else FontWeight.Normal);Spacer(Modifier.height(4.dp));Box(Modifier.width(54.dp).height(2.dp).background(if(tab==n)GoldB else Color.Transparent))}}
 }
}
