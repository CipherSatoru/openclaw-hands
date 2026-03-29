package com.openclaw.hands;

import android.util.Log;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;

public class WebPanel {

    public static String html(String ip, int port) {
        return "<!DOCTYPE html><html><head>" +
            "<meta charset='utf-8'>" +
            "<meta name='viewport' content='width=device-width,initial-scale=1'>" +
            "<title>OpenClaw Hands</title>" +
            "<style>" +
            "*{margin:0;padding:0;box-sizing:border-box}" +
            "body{font-family:system-ui;background:#0a0a0a;color:#e0e0e0;padding:12px}" +
            "h1{color:#2196F3;font-size:20px;margin-bottom:8px}" +
            ".status{background:#111;border:1px solid #333;border-radius:8px;padding:10px;margin-bottom:10px}" +
            ".status b{color:#4CAF50}" +
            ".grid{display:grid;grid-template-columns:1fr 1fr;gap:6px;margin-bottom:10px}" +
            ".btn{background:#1a1a2e;border:1px solid #333;color:#fff;padding:12px 8px;" +
            "border-radius:8px;font-size:14px;cursor:pointer;touch-action:manipulation}" +
            ".btn:active{background:#2196F3}" +
            ".btn.full{grid-column:span 2}" +
            ".btn.nav{background:#16213e}" +
            ".btn.danger{background:#4a1a1a;border-color:#662222}" +
            "#screen{width:100%;background:#000;border-radius:8px;margin-bottom:10px;touch-action:none}" +
            "input[type=text]{width:100%;padding:10px;background:#111;border:1px solid #333;" +
            "color:#fff;border-radius:8px;font-size:14px;margin-bottom:6px}" +
            ".section{margin-bottom:12px}" +
            ".section h2{font-size:14px;color:#888;margin-bottom:6px}" +
            "#log{background:#111;border:1px solid #333;border-radius:8px;padding:8px;" +
            "font-family:monospace;font-size:11px;max-height:120px;overflow-y:auto}" +
            "</style></head><body>" +
            "<h1>OpenClaw Hands</h1>" +
            "<div class='status' id='status'>Connecting...</div>" +
            "<canvas id='screen' width='360' height='640'></canvas>" +
            "<div class='grid'>" +
            "<button class='btn nav' onclick='sendKey(3)'>Home</button>" +
            "<button class='btn nav' onclick='sendKey(4)'>Back</button>" +
            "<button class='btn nav' onclick='sendKey(187)'>Recents</button>" +
            "<button class='btn nav' onclick='doPost(\"/notifications\")'>Notif</button>" +
            "</div>" +
            "<div class='section'><h2>Type</h2>" +
            "<input type='text' id='typeBox' placeholder='Type here...' onkeydown='if(event.key==\"Enter\")sendType()'>" +
            "<button class='btn full' onclick='sendType()'>Send Text</button></div>" +
            "<div class='section'><h2>Speak</h2>" +
            "<input type='text' id='speakBox' placeholder='Say something...' onkeydown='if(event.key==\"Enter\")sendSpeak()'>" +
            "<button class='btn full' onclick='sendSpeak()'>Speak</button></div>" +
            "<div class='grid'>" +
            "<button class='btn' onclick='swipe(0.5,0.8,0.5,0.2,500)'>Scroll Up</button>" +
            "<button class='btn' onclick='swipe(0.5,0.2,0.5,0.8,500)'>Scroll Down</button>" +
            "<button class='btn' onclick='doPost(\"/screenshot\")'>Screenshot</button>" +
            "<button class='btn' onclick='getApps()'>Apps</button>" +
            "</div>" +
            "<div class='section'><h2>Apps</h2>" +
            "<div id='apps' class='grid'></div></div>" +
            "<div class='section'><h2>Log</h2><div id='log'></div></div>" +
            "<script>" +
            "const BASE='http://"+ip+":"+port+"';" +
            "let canvas=document.getElementById('screen');" +
            "let ctx=canvas.getContext('2d');" +
            "let ws=null;" +
            "function log(m){let l=document.getElementById('log');l.innerHTML+=m+'\\n';l.scrollTop=l.scrollHeight}" +
            "function connectScreen(){" +
            "try{ws=new WebSocket('ws://"+ip+":"+port+"/ws/screen');ws.binaryType='arraybuffer';" +
            "ws.onmessage=function(e){let b=new Blob([e.data],{type:'image/jpeg'});let u=URL.createObjectURL(b);" +
            "let img=new Image();img.onload=function(){ctx.drawImage(img,0,0,canvas.width,canvas.height);URL.revokeObjectURL(u)};img.src=u};" +
            "ws.onopen=function(){log('Screen connected');};" +
            "ws.onclose=function(){log('Screen disconnected, reconnecting...');setTimeout(connectScreen,3000)};" +
            "}catch(e){log('WS error: '+e)}}" +
            "function doPost(path,body){fetch(BASE+path,{method:'POST',body:body||''}).then(r=>r.json()).then(j=>log(path+': '+JSON.stringify(j))).catch(e=>log('Error: '+e))}" +
            "function sendKey(code){doPost('/key',''+code)}" +
            "function sendType(){let t=document.getElementById('typeBox').value;if(t){doPost('/type',t);document.getElementById('typeBox').value=''}}" +
            "function sendSpeak(){let t=document.getElementById('speakBox').value;if(t){doPost('/speak',t);document.getElementById('speakBox').value=''}}" +
            "function swipe(x1,y1,x2,y2,d){let w=canvas.width,h=canvas.height;doPost('/swipe',Math.round(x1*w)+','+Math.round(y1*h)+','+Math.round(x2*w)+','+Math.round(y2*h)+','+d)}" +
            "function getApps(){fetch(BASE+'/apps').then(r=>r.json()).then(a=>{let d=document.getElementById('apps');d.innerHTML='';" +
            "a.slice(0,12).forEach(app=>{let b=document.createElement('button');b.className='btn';b.textContent=app.name.substring(0,12);" +
            "b.onclick=()=>doPost('/open-app',app.package);d.appendChild(b)})})}" +
            "canvas.addEventListener('click',function(e){let r=canvas.getBoundingClientRect();" +
            "let x=Math.round((e.clientX-r.left)/r.width*canvas.width);" +
            "let y=Math.round((e.clientY-r.top)/r.height*canvas.height);" +
            "doPost('/tap',x+','+y)});" +
            "let touchStart=null;canvas.addEventListener('touchstart',function(e){e.preventDefault();touchStart=e.touches[0]});" +
            "canvas.addEventListener('touchend',function(e){e.preventDefault();if(touchStart){let t=e.changedTouches[0];" +
            "let r=canvas.getBoundingClientRect();" +
            "let x1=Math.round((touchStart.clientX-r.left)/r.width*canvas.width);" +
            "let y1=Math.round((touchStart.clientY-r.top)/r.height*canvas.height);" +
            "let x2=Math.round((t.clientX-r.left)/r.width*canvas.width);" +
            "let y2=Math.round((t.clientY-r.top)/r.height*canvas.height);" +
            "if(Math.abs(x2-x1)<10&&Math.abs(y2-y1)<10){doPost('/tap',x1+','+y1)}" +
            "else{doPost('/swipe',x1+','+y1+','+x2+','+y2+',300')}touchStart=null}});" +
            "fetch(BASE+'/status').then(r=>r.json()).then(s=>{document.getElementById('status').innerHTML=" +
            "'<b>Connected</b> | IP: "+ip+":"+port+" | Stream: '+s.streaming+' | TTS: '+s.tts}).catch(e=>{document.getElementById('status').textContent='Cannot connect'})" +
            ";connectScreen();" +
            "</script></body></html>";
    }
}
