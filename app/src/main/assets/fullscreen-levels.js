(function () {
  'use strict';
  function byId(id) {return document.getElementById(id);}
  var meter=byId('fullscreenLevelFeedback'), label=byId('fullscreenLevelLabel');
  var value=byId('fullscreenLevelValue'), fill=byId('fullscreenLevelFill');
  var settings=byId('fullscreenLevelSettings'), gesture=null, hideTimer=0, nextRequest=0;
  var controls={
    brightness:{title:'亮度',slider:byId('fullscreenBrightness'),output:byId('fullscreenBrightnessValue'),request:0},
    volume:{title:'音量',slider:byId('fullscreenVolume'),output:byId('fullscreenVolumeValue'),request:0}
  };

  function available() {
    return !!(window.PlayerWindow && PlayerWindow.readFullscreenLevel && PlayerWindow.setFullscreenLevel);
  }
  function read(control) {
    if (!available()) return null;
    try {return JSON.parse(PlayerWindow.readFullscreenLevel(control));}
    catch (error) {return null;}
  }
  function percentage(control, level, current) {
    if (control==='brightness') return current;
    return Math.round(100*Math.max(0,current-level[0])/Math.max(1,level[1]-level[0]));
  }
  function paintSlider(control, level, current) {
    var row=controls[control], slider=row.slider;
    slider.disabled=!level || !level[3];
    if (level) {
      slider.min=level[0]; slider.max=level[1]; slider.value=current;
    }
    var display=level ? percentage(control,level,current)+'%' : '当前不可调节';
    row.output.textContent=display;
    slider.setAttribute('aria-valuetext',level&&!level[3] ? display+'，当前设备音量固定' : display);
  }
  function paintMeter(control, level, current) {
    var percent=percentage(control,level,current);
    meter.setAttribute('data-control',control);
    label.textContent=controls[control].title;
    value.textContent=level[3] ? percent+'%' : '固定';
    fill.style.width=percent+'%';
    meter.hidden=false;
  }
  function send(control, current) {
    var row=controls[control];
    row.request=++nextRequest;
    try {PlayerWindow.setFullscreenLevel(row.request,control,current);}
    catch (error) {row.request=0;}
  }
  function applied(request,control,level) {
    var row=controls[control];
    if (!row || request!==row.request) return;
    row.request=0;
    if (!settings.hidden) paintSlider(control,level,level&&level[2]);
    if (level && !meter.hidden && meter.getAttribute('data-control')===control)
      paintMeter(control,level,level[2]);
  }
  function begin(x, bounds) {
    var control=x-bounds.left < bounds.width/2 ? 'brightness' : 'volume';
    var level=read(control);
    if (!level || !bounds.height) return false;
    clearTimeout(hideTimer);
    meter.hidden=true;
    gesture={control:control,level:level,travel:Math.max(100,bounds.height*.66),last:level[2]};
    return true;
  }
  function move(dy) {
    if (!gesture) return;
    var level=gesture.level, control=gesture.control;
    var proposed=level[3] ? Math.round(level[2]-dy/gesture.travel*(level[1]-level[0])) : level[2];
    var current=Math.max(level[0],Math.min(level[1],proposed));
    if (meter.hidden || current!==gesture.last) paintMeter(control,level,current);
    if (level[3] && current!==gesture.last) send(control,current);
    gesture.last=current;
  }
  function end(cancelled) {
    gesture=null;
    clearTimeout(hideTimer);
    if(cancelled) meter.hidden=true;
    else hideTimer=setTimeout(function(){meter.hidden=true;},680);
  }
  function open(show) {
    settings.hidden=!show || !available();
    if(settings.hidden)return;
    Object.keys(controls).forEach(function(control) {
      var level=read(control);
      paintSlider(control,level,level&&level[2]);
    });
  }
  Object.keys(controls).forEach(function(control){
    controls[control].slider.oninput=function(){
      if(settings.hidden || !document.body.classList.contains('full'))return;
      var level=read(control);
      if(!level || !level[3])return;
      paintSlider(control,level,Number(this.value));
      send(control,Number(this.value));
    };
  });
  window.replayFullscreenLevels={available:available,begin:begin,move:move,end:end,open:open,applied:applied};
}());
