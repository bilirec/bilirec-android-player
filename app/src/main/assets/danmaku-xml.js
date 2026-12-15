(function () {
  "use strict";

  var button = document.getElementById("xmlExportButton");
  if (!button) return;

  function message(key) {
    var text = window.AppLanguage ? window.AppLanguage.text(key) : key;
    if (window.replayPlayer) window.replayPlayer.say(text);
  }

  function exported(count, skipped) {
    var template = skipped ? "已导出 {0} 条互动，跳过 {1} 行" : "已导出 {0} 条互动";
    var text = window.AppLanguage
      ? window.AppLanguage.format(template, count, skipped)
      : template.replace("{0}", count).replace("{1}", skipped);
    if (window.replayPlayer) window.replayPlayer.say(text);
  }

  button.addEventListener("click", function () {
    if (!window.PlayerWindow || typeof window.PlayerWindow.exportCurrentXml !== "function") {
      message("请在 Android 应用内导出 XML");
      return;
    }
    var source = window.replayPlayer && window.replayPlayer.xmlSource && window.replayPlayer.xmlSource();
    if (source && source.kind === "loading") {
      message("弹幕正在读取，请稍候");
      return;
    }
    window.PlayerWindow.exportCurrentXml(source ? source.kind : "", source && source.token || "", source && source.name || "");
  });

  window.onDanmakuXmlExport = function (state, count, skipped) {
    button.disabled = state === "working" || state === "saving";
    switch (state) {
      case "working": message("正在转换弹幕…"); break;
      case "saved": exported(count, skipped); break;
      case "empty": message("文件中没有有效的弹幕或互动"); break;
      case "source": message("无法读取当前弹幕，请重新打开 JSONL 文件"); break;
      case "error": message("转换失败，请检查 JSONL 文件和保存位置"); break;
      case "picker": message("无法打开系统文件选择器"); break;
    }
  };
}());
