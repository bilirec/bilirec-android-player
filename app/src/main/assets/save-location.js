(function () {
  'use strict';
  var rows={};

  function element(parent,tag,text,className) {
    var item=document.createElement(tag);
    if(text)item.textContent=text;
    if(className)item.className=className;
    parent.appendChild(item);
    return item;
  }

  function action(parent,text,callback) {
    var button=element(parent,'button',text,'quiet');
    button.type='button';
    button.onclick=callback;
    return button;
  }

  window.replaySaveLocationChanged=function () {
    if (!window.StorageBridge) return;
    var settings;
    try {settings=JSON.parse(StorageBridge.status());}
    catch (error) {return;}
    Object.keys(rows).forEach(function (kind) {
      var row=rows[kind], current=settings[kind];
      if (!current) return;
      row.value.textContent=current.label;
      row.reset.hidden=!current.custom;
    });
  };

  window.replayAddStorageSettings=function (host,group) {
    if (!window.StorageBridge) return;
    rows={};
    var card=group(host,'文件保存位置');
    element(card,'p','新任务使用这里选定的位置。可选择手机存储或 SD 卡上的可写文件夹。');
    [['downloads','下载录像'],['exports','压制成片']].forEach(function (entry) {
      var kind=entry[0], title=entry[1];
      var row=element(card,'div','','saveLocationRow');
      element(row,'strong',title);
      var value=element(row,'p','正在读取保存位置…','saveLocationPath');
      var actions=element(row,'div','','saveLocationActions');
      action(actions,'选择文件夹',function () {StorageBridge.choose(kind);}).setAttribute('aria-label',title+'的保存文件夹');
      var reset=action(actions,'恢复默认',function () {StorageBridge.reset(kind);});
      reset.setAttribute('aria-label','恢复'+title+'的默认位置');
      reset.hidden=true;
      rows[kind]={value:value,reset:reset};
    });
    window.replaySaveLocationChanged();
  };
}());
