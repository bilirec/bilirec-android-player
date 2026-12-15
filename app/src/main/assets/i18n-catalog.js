window.ReplayUiCatalog = String.raw`
软件解码跳转较慢，超时将自动切换到 WebView。|軟件解碼跳轉較慢，逾時將自動切換至 WebView。|Seeking is taking a while. WebView will take over if it times out.|シークに時間がかかっています。タイムアウトすると WebView に切り替えます。
软件解码跳转未完成，已切换到 WebView。|軟件解碼未能完成跳轉，已切換至 WebView。|Software seeking stalled. Switched to WebView.|シークが完了しなかったため WebView に切り替えました。
AV1 解码卡顿，可尝试软件解码。|AV1 解碼不順，可試用軟件解碼。|AV1 playback is stalling. Try software decoding.|AV1 の再生が不安定です。ソフトウェアデコードをお試しください。
本次切换到软件解码|本次切換至軟件解碼|Use software for this video|この動画のみソフトウェアで再生
用 WebView 继续播放|用 WebView 繼續播放|Resume in WebView|WebView で再開
软件解码的音轨准备或播放失败。|軟件解碼無法準備或播放音軌。|Software mode could not prepare or play the audio.|ソフトウェア再生で音声を準備または再生できませんでした。
软件解码读取录像数据失败。|軟件解碼讀取錄影資料失敗。|Software decoding could not read video data.|動画データを読み込めませんでした。
软件解码等待画面超时。|軟件解碼等候畫面逾時。|Software decoding timed out waiting for a frame.|デコードしたフレームの待機がタイムアウトしました。
软件解码无法打开视频轨道。|軟件解碼無法開啟影片軌道。|Software decoding could not open the video track.|ビデオトラックを開けませんでした。
忽略|略過|Dismiss|閉じる
软件解码等待较久，可以改用 WebView。|軟件解碼等候較久，可改用 WebView。|Software decoding is taking a while. Try WebView.|ソフトウェア再生に時間がかかっています。WebView をお試しください。
正在准备软件解码|正在準備軟件解碼|Preparing software playback|ソフトウェア再生の準備中
开录时间|開錄時間|Start|録画開始
时长|時長|Duration|長さ
停录时间|停錄時間|End|録画終了
间隔|間隔|Gap|空白
重叠|重疊|Overlap|重複
录制可能不完整|錄影可能不完整|Possible recording gap|録画に抜けの可能性があります
正在核对各段时长|正在核對各段時長|Checking segment durations|各区間の長さを確認中
时间信息不足，暂无法判断完整性|時間資料不足，暫時無法判斷完整性|Timing unavailable. Continuity unknown.|時間情報が不足しているため判定できません
部分时长待确认|部分時長待確認|Some durations are unknown|一部の長さは未確認です
录制完整（相邻间隔不超过 60 秒）|錄影完整（相鄰間隔不超過 60 秒）|Complete (no gap over 60 seconds)|録画は連続しています（間隔は60秒以内）
请先连接站源并选择录像|請先連接錄播站，再選擇錄影。|Connect to a recording server and select a recording.|先に録画サーバーに接続し、録画を選んでください。
站点未返回录像文件|錄播站沒有傳回錄影檔。|The server did not return a recording file.|サーバーから録画ファイルが返されませんでした。
该条目没有有效的 FMP4 视频文件头|這個項目的 fMP4 檔頭無效。|This recording has an invalid fMP4 header.|この録画の fMP4 ヘッダーが無効です。
该条目没有有效的 TS 视频文件头|這個項目的 TS 檔頭無效。|This recording has an invalid TS header.|この録画の TS ヘッダーが無効です。
fMP4 录像缺少初始化信息或完整的媒体数据|fMP4 錄影缺少初始化資料，或影音資料不完整。|The fMP4 recording is missing initialization data or complete media data.|fMP4 録画に初期化情報がないか、映像・音声データが不完全です。
这个文件夹里没有可选的录像、弹幕或字幕文件。请选择直接存放录像的子文件夹，或逐个选择文件。|這個資料夾沒有可選的錄影、彈幕或字幕檔。請選擇存放錄影的子資料夾，或逐個選檔。|This folder has no recordings, comments, or subtitles to open. Open the subfolder containing the recording or choose the files individually.|このフォルダーに選択できる録画・コメント・字幕ファイルはありません。録画が入っているサブフォルダーを開くか、ファイルを個別に選んでください。
无法创建录像播放缓存|無法建立錄影播放快取。|Couldn't create the playback cache.|再生用のキャッシュを作成できませんでした。
可用空间不足，准备录像需要大约一份原片大小的临时空间|可用空間不足。準備錄影所需的暫存空間約相等於原檔大小。|Not enough storage. Preparing a recording needs temporary space roughly equal to the original file size.|空き容量が不足しています。再生の準備には元のファイルと同程度の一時領域が必要です。
剩余空间不足，未能完成录像转封装|剩餘空間不足，無法完成錄影重新封裝。|Ran out of storage while remuxing the recording.|空き容量が不足し、録画の再多重化を完了できませんでした。
无法准备这段录像|無法準備這段錄影。|Couldn't prepare this recording for playback.|この録画を再生できる状態にすることができませんでした。
无法读取录像的音视频轨道，请确认文件已录制完整|無法讀取錄影的音訊及視訊軌，請確認檔案已錄製完成。|Couldn't read the audio and video tracks. Check that the recording is complete.|映像・音声トラックを読み取れません。録画が完了しているか確認してください。
录像中没有可读取的视频轨道|錄影內沒有可讀取的視訊軌。|No readable video track was found in the recording.|録画に読み取り可能な映像トラックがありません。
无法播放加密录像|無法播放已加密的錄影。|Encrypted recordings cannot be played.|暗号化された録画は再生できません。
录像数据包过大|錄影資料封包過大。|A packet in the recording is too large.|録画のデータパケットが大きすぎます。
Bilirec 播放器|Bilirec 播放器|Bilirec Player|Bilirec Player
应用语言|應用程式語言|App language|アプリの言語
App 语言|應用程式語言|App language|アプリの言語
选择应用语言|選擇應用程式語言|Choose app language|アプリの言語を選択
继续|繼續|Continue|続ける
取消|取消|Cancel|キャンセル
应用|套用|Apply|適用
关闭|關閉|Close|閉じる
返回|返回|Back|戻る
确定|確定|OK|OK
知道了|明白|OK|OK
正在读取字幕…|正在讀取字幕…|Loading subtitles…|字幕を読み込み中…
正在翻译字幕 · {0}/{1}|正在翻譯字幕 · {0}/{1}|Translating subtitles · {0}/{1}|字幕を翻訳中 · {0}/{1}
跳过字幕翻译|略過字幕翻譯|Skip subtitle translation|字幕の翻訳をスキップ
字幕翻译失败 · 使用原文|字幕翻譯失敗 · 顯示原文|Subtitle translation failed · Showing originals|字幕の翻訳に失敗 · 原文を表示
重译字幕|重新翻譯字幕|Retry translation|字幕を再翻訳
当前字幕：已翻译|目前字幕：譯文|Subtitles: translated|字幕：翻訳済み
重试|重試|Retry|再試行
跳过|略過|Skip|スキップ
上一页|上一頁|Previous|前へ
下一页|下一頁|Next|次へ
开始使用|開始使用|Get started|使い始める
关闭指引|關閉指南|Close guide|ガイドを閉じる
使用指引|使用指南|User guide|使い方
使用指引 · 第 {0} / {1} 页|使用指南 · 第 {0} / {1} 頁|User guide · {0} / {1}|使い方 · {0} / {1} ページ
打开录像，看弹幕和字幕|開啟錄影，觀看彈幕及字幕|Watch recordings with comments and subtitles|録画をコメント・字幕付きで見る
打开本机文件|開啟裝置上的檔案|Open files on this device|端末内のファイルを開く
点「打开文件」选择录像，也可以同时选取同名的 JSONL 或 XML 弹幕、VTT 或 SRT 字幕。|撳「開啟檔案」選擇錄影，亦可同時選取同名的 JSONL 或 XML 彈幕檔，以及 VTT 或 SRT 字幕檔。|Tap Open files to choose a recording. You can also select matching JSONL or XML comments and VTT or SRT subtitles.|「ファイルを開く」から録画を選びます。同じ名前の JSONL・XML コメントや VTT・SRT 字幕も一緒に選べます。
播放与全屏|播放與全螢幕|Playback and fullscreen|再生と全画面
双击画面播放或暂停，拖进度条定位。「叠层」可开关字幕、弹幕、礼物等内容。全屏时在左半边上下滑调亮度，右半边调音量。|輕觸畫面兩下可播放或暫停，拖動進度列可跳至指定位置。在「疊加顯示」開關字幕、彈幕及禮物等內容。全螢幕時，於左邊上下掃動可調校亮度，右邊則可調校音量。|Double-tap the video to play or pause and drag the seek bar to move through it. Use Overlays to toggle subtitles, comments, and gifts. In fullscreen, swipe vertically on the left for brightness or on the right for volume.|画面をダブルタップして再生・一時停止し、シークバーで移動できます。「オーバーレイ」で字幕・コメント・ギフトなどの表示を切り替えます。全画面では左側を上下にスワイプすると明るさ、右側では音量を調整できます。
浏览这段录像的互动|瀏覽這段錄影的互動|Browse recording activity|録画の反応を確認する
弹幕区默认跟随播放。点「跟随中 · 点击浏览全部」查看整段，点放大镜搜正文、译文、用户名或 UID。点一条互动可查看详情或跳转。|彈幕區預設跟隨播放。撳「跟隨播放中 · 按此瀏覽全部」可查看整段錄影，並可透過放大鏡搜尋內容、譯文、用戶名稱或 UID。點選一項互動，可查看詳情或跳至相關位置。|Comments follow playback by default. Tap the follow button to browse all activity. Use Search to find text, translations, usernames, or UIDs. Tap an item to see details or jump to its time.|コメントは再生位置に連動します。「再生に連動中 · すべて見る」で全件を表示でき、虫眼鏡から本文・翻訳・ユーザー名・UIDを検索できます。項目をタップすると詳細を表示し、該当位置に移動できます。
连接录播站|連接錄播站|Connect a recording server|録画サーバーに接続する
添加站源|新增錄播站|Add a server|サーバーを追加
在「在线播放与站源」填写 Bilirec 站点地址并连接。需要账号的站点也可填写登录信息。|在「網上播放與錄播站」輸入 Bilirec 網站網址，然後連線。如網站需要登入，可一併填寫帳戶資料。|Open Online playback & servers, enter a Bilirec server address, and connect. You can enter credentials if the server requires them.|「オンライン」で Bilirec サーバーのアドレスを入力して接続します。必要に応じてログイン情報も入力できます。
按日期找录像|按日期尋找錄影|Find recordings by date|日付で録画を探す
选择录播文件夹和日期，可在线播放录像，也可下载后在本地页的「已下载录像」打开。|選擇錄播資料夾及日期，即可在網上播放錄影，或下載後在本機頁面的「已下載錄影」開啟。|Select a recording folder and date. Stream the recording or download it and open it from Downloaded recordings on the Local tab.|録画フォルダーと日付を選ぶと、オンラインで再生できます。ダウンロードした録画はローカルタブの「ダウンロード済みの録画」から開けます。
翻译互动|翻譯互動|Translate activity|コメントを翻訳する
打开互动详情即可翻译正文。翻译服务可在设置中切换，也可添加自定义服务。|開啟互動詳情即可翻譯內容。你可在設定中切換翻譯服務，亦可新增自訂服務。|Open an item to translate its text. Switch translation services or add a custom provider in Settings.|コメントの詳細から本文を翻訳できます。設定で翻訳サービスを切り替えたり、カスタムサービスを追加したりできます。
压制视频与导出弹幕|壓製影片與匯出彈幕|Export video and comments|動画・コメントを書き出す
保存带叠层的成片|儲存含疊加內容的影片|Save video with overlays|オーバーレイ付きの動画を保存する
打开本地或已下载的录像，点「压制视频」，选择要写入的叠层。可在压制任务列表查看进度和保存成片。|開啟本機或已下載的錄影，撳「壓製影片」，然後選擇要寫入的疊加內容。你可在壓製工作清單查看進度並儲存成品。|Open a local or downloaded recording, tap Export video, and choose which overlays to burn in. The export queue shows progress and lets you save the result.|端末内またはダウンロード済みの録画を開き、「動画を書き出す」で焼き込む内容を選びます。進行状況の確認と保存は書き出し一覧から行えます。
导出弹幕 XML|匯出彈幕 XML|Export comment XML|コメント XML を書き出す
已打开 JSONL 弹幕时，点「导出弹幕 XML」即可选择保存位置。也可以先选择一个 JSONL 文件单独转换。|如已開啟 JSONL 彈幕，撳「匯出彈幕 XML」即可選擇儲存位置。你亦可單獨選取一個 JSONL 檔案作轉換。|If you’ve opened JSONL comments, tap Export comment XML to choose where to save the XML. You can also convert a JSONL file on its own.|JSONL のコメントを開いている場合は、「コメント XML を書き出す」をタップして保存先を選びます。JSONL ファイルだけを選んで変換することもできます。
选择 JSONL 文件|選擇 JSONL 檔案|Choose JSONL file|JSONL ファイルを選択
当前没有可导出的 JSONL。先选择一个 JSONL 文件，再选择 XML 的保存位置。|目前未有可匯出的 JSONL。請先選取 JSONL 檔案，再選擇 XML 的儲存位置。|Choose a JSONL file to convert, then choose where to save the XML.|変換する JSONL ファイルを選んでから、XML の保存先を選んでください。
当前弹幕已经是 XML 格式。要转换其他弹幕，请选择对应的 JSONL 文件。|目前的彈幕已是 XML 格式。如要轉換其他彈幕，請選取對應的 JSONL 檔案。|These comments are already in XML format. To convert other comments, choose their JSONL file.|現在のコメントはすでに XML 形式です。別のコメントを変換するには、その JSONL ファイルを選んでください。
弹幕正在读取，请稍候|正在讀取彈幕，請稍候|Loading comments. Please wait.|コメントを読み込んでいます。しばらくお待ちください
无法读取当前弹幕，请重新打开 JSONL 文件|未能讀取目前的彈幕，請重新開啟 JSONL 檔案|Couldn't read the current comments. Reopen the JSONL file.|現在のコメントを読み込めません。JSONL ファイルを開き直してください
在设置中可分别指定录像下载和成片的默认目录。|可在設定分別指定下載錄影及壓製成品的預設資料夾。|In Settings, choose separate default folders for downloads and exported videos.|設定でダウンロードと動画の書き出し先を個別に指定できます。
正在转换弹幕…|正在轉換彈幕…|Converting comments…|コメントを変換中…
已导出 {0} 条互动|已匯出 {0} 項互動|Exported {0} items|{0} 件を書き出しました
已导出 {0} 条互动，跳过 {1} 行|已匯出 {0} 項互動，略過 {1} 行|Exported {0} items, skipped {1} lines|{0} 件を書き出しました。{1} 行をスキップしました
文件中没有有效的弹幕或互动|檔案內沒有有效的彈幕或互動|The file has no valid comments or activity|有効なコメントや反応がファイルにありません
转换失败，请检查 JSONL 文件和保存位置|轉換失敗，請檢查 JSONL 檔案及儲存位置|Conversion failed. Check the JSONL file and the destination.|変換できませんでした。JSONL ファイルと保存先を確認してください
请在 Android 应用内导出 XML|請在 Android 應用程式內匯出 XML|Export XML in the Android app|Android アプリで XML を書き出してください
无法打开系统文件选择器|未能開啟系統檔案選擇器|Couldn't open the system file picker|システムのファイル選択画面を開けませんでした
本地播放与压制|本機播放及壓製|Local|ローカル
在线播放与站源|網上播放與錄播站|Online|オンライン
支持信息与设置|設定及支援|Settings|設定
本地播放|本機播放|Local playback|ローカル再生
在线播放|網上播放|Online playback|オンライン再生
设置|設定|Settings|設定
主导航|主選單|Main navigation|メインナビゲーション
录播回放|錄播重溫|Recording playback|録画の再生
在线回放|網上重溫|Online replay|オンライン再生
打开文件|開啟檔案|Open files|ファイルを開く
打开一段录播|開啟錄影|Open a recording|録画を開く
选择本地文件|選擇本機檔案|Choose local files|端末内のファイルを選択
可同时选择录像、弹幕和字幕|可同時選擇錄影、彈幕及字幕|Choose recording, comments, and subtitles together|録画、コメント、字幕をまとめて選択できます
录像|錄影|Recording|録画
录播站|錄播站|Recording server|録画サーバー
直播间|直播間|Live room|配信ルーム
弹幕|彈幕|Live comments|コメント
弹幕区|彈幕區|Comments|コメント欄
礼物|禮物|Gift|ギフト
上舰|上艦|Membership|艦隊加入
醒目留言（SC）|醒目留言（SC）|Super Chat (SC)|スーパーチャット（SC）
字幕|字幕|Subtitles|字幕
弹幕与互动|彈幕及互動|Comments & activity|コメント・反応
互动记录|互動記錄|Activity|反応の記録
选择弹幕文件|選擇彈幕檔案|Choose comment file|コメントファイルを選択
选择 VTT 或 SRT|選擇 VTT 或 SRT|Choose VTT or SRT|VTT または SRT を選択
选择 JSONL 或 XML|選擇 JSONL 或 XML|Choose JSONL or XML|JSONL または XML を選択
选择 MP4、FLV、fMP4、TS 等录像|選擇 MP4、FLV、fMP4、TS 等錄影檔|Choose an MP4, FLV, fMP4, TS, or other recording|MP4・FLV・fMP4・TS などの録画を選択
本地视频播放器|本機影片播放器|Local video player|ローカル動画プレーヤー
录播文件|錄播檔案|Recording files|録画ファイル
系统多选文件|從系統選取多個檔案|Select multiple files|複数のファイルを選択
从文件夹配对导入|從資料夾匯入配對檔案|Import matching files from folder|フォルダーから同名ファイルを取り込む
打开系统文件管理后，长按同一目录中的第一个文件进入多选模式，再点选其余录像、弹幕或字幕，最后点「打开」。|開啟系統檔案管理員後，長按同一資料夾內的首個檔案開始多選，再選取其餘錄影、彈幕或字幕，然後撳「開啟」。|In the system file picker, press and hold the first file until multi-select starts. Select the other recordings, comment files, or subtitles in that folder and tap Open.|システムのファイル選択画面で最初のファイルを長押しします。同じフォルダーの録画・コメント・字幕を追加で選び、「開く」をタップします。
完成|完成|Done|完了
全部|全部|All|すべて
主题设置|主題設定|Theme settings|テーマ設定
播放|播放|Play|再生
暂停|暫停|Pause|一時停止
全屏|全螢幕|Fullscreen|全画面
退出全屏|離開全螢幕|Exit fullscreen|全画面を終了
返回播放器，退出全屏|返回播放器並離開全螢幕|Go back and exit fullscreen|全画面を終了してプレーヤーに戻る
视频进度|影片進度|Video position|再生位置
重试播放|重試播放|Retry playback|再生を再試行
播放速度|播放速度|Playback speed|再生速度
双击播放 · 左右滑动快进快退 · 长按 2×|輕觸兩下播放 · 左右掃動快轉或倒帶 · 長按以 2× 播放|Double-tap to play · Swipe to seek · Hold for 2×|ダブルタップで再生 · 横スワイプでシーク · 長押しで 2 倍速
显示或隐藏控制栏，双击画面播放或暂停|顯示或隱藏控制列，輕觸畫面兩下可播放或暫停|Show or hide controls. Double-tap to play or pause.|操作バーを表示・非表示。ダブルタップで再生・一時停止
后退 5 秒|倒退 5 秒|Back 5 seconds|5 秒戻る
前进 5 秒|前進 5 秒|Forward 5 seconds|5 秒進む
快进 2×|2× 快速播放|Fast forward 2×|2 倍速
退出播放|結束播放|Close playback|再生を終了
播放诊断|播放診斷|Playback diagnostics|再生診断
已读取至片尾|已讀取至片尾|Read to end|末尾まで読込済み
已预读|已預讀|Read ahead|先読み
使用缓存播放|使用快取播放|Playing from buffer|バッファから再生中
缓冲时长未知|緩衝時長未知|Buffer duration unknown|バッファ時間不明
未报告|未回報|Not reported|報告なし
接收速度|接收速度|Transfer rate|受信速度
正在续读|正在續讀|Resuming transfer|再取得中
成功续读|成功續讀|Resumed transfers|再取得成功
原位恢复尝试|原位恢復嘗試|Playback retries|再生再試行
丢帧|掉幀|Dropped frames|落ちたフレーム
读取中断|讀取中斷|Transfer interrupted|受信中断
等待站源数据|等待站源資料|Waiting for server|サーバー応答待ち
等待解码或渲染|等待解碼或繪製|Waiting for playback|デコード・描画待ち
等待可播放数据|等待可播放資料|Waiting for media|データ待ち
正在跳转|正在跳轉|Seeking|シーク中
播放错误|播放錯誤|Playback error|再生エラー
播放中|播放中|Playing|再生中
缓冲速度 —|緩衝速度 —|Buffering speed —|バッファリング速度 —
缓冲速度 {0}|緩衝速度 {0}|Buffering speed {0}|バッファリング速度 {0}
先播放，弹幕就绪后叠加|先播放，彈幕備妥後疊加顯示|Play now and show comments when ready|先に再生し、コメントの読み込み後に表示
打开录播站下载的 JSONL 或 XML 文件|開啟由錄播站下載的 JSONL 或 XML 檔案|Open a JSONL or XML file from the recording server|録画サーバーから入手した JSONL・XML ファイルを開いてください
还没有弹幕记录|暫無彈幕記錄|No comments yet|コメントはまだありません
添加字幕|加入字幕|Add subtitles|字幕を追加
更换字幕|更換字幕|Change subtitles|字幕を変更
当前无字幕|目前沒有字幕|No subtitles|字幕なし
当前字幕|目前字幕|Current subtitles|現在の字幕
当前字幕：原有字幕|目前字幕：原有字幕|Subtitles: Original|字幕：元の字幕
清除|清除|Clear|クリア
移除|移除|Remove|取り除く
删除|刪除|Delete|削除
查看片尾后记录|查看影片結束後的記錄|Show activity after the recording|録画終了後の記録を見る
上下拖动调整弹幕区高度|上下拖動以調整彈幕區高度|Drag vertically to resize comments|上下にドラッグしてコメント欄の高さを調整
部分记录超出片长，查看详情|部分記錄超出影片時長，查看詳情|Some activity is after the recording. View details.|録画終了後の記録があります。詳細を表示
弹幕区筛选|篩選彈幕區|Filter comments|コメント欄を絞り込む
检索本段互动|搜尋這段錄影的互動|Search this recording's activity|この録画の反応を検索
搜正文、译文、用户名或 UID|搜尋內容、譯文、用戶名稱或 UID|Search text, translations, usernames, or UID|本文、翻訳、ユーザー名、UID を検索
弹|彈|Chat|コメ
右侧弹幕区|右邊的彈幕區|Side comments panel|右側のコメント欄
展开右侧弹幕区|展開右邊的彈幕區|Show side comments panel|右側のコメント欄を表示
收起右侧弹幕区|收起右邊的彈幕區|Hide side comments panel|右側のコメント欄を閉じる
跟随中 · 点击浏览全部|跟隨播放中 · 按此瀏覽全部|Following · Tap to browse all|再生に連動中 · すべて見る
跟随中|跟隨播放中|Following|再生に連動中
检索中|搜尋中|Searching|検索中
浏览中|瀏覽中|Browsing|閲覧中
浏览全部|瀏覽全部|Browse all|すべて見る
暂停跟随|暫停跟隨|Stop following|連動を一時停止
恢复跟随|繼續跟隨|Follow playback|再生に連動
返回跟随|返回跟隨播放|Return to following|再生連動に戻る
跟随中 · 点击暂停跟随|跟隨播放中 · 按此暫停|Following · Tap to pause following|再生に連動中 · 一時停止
浏览中 · 点击恢复跟随|瀏覽中 · 按此繼續跟隨|Browsing · Tap to follow playback|閲覧中 · 再生に連動
检索中 · 点击恢复跟随|搜尋中 · 按此繼續跟隨|Searching · Tap to follow playback|検索中 · 再生に連動
播放这一刻|跳至此刻播放|Play from here|ここから再生
片尾后|影片結束後|After recording|録画終了後
片尾后还有 {0} 条|影片結束後尚有 {0} 項記錄|{0} items after the recording|録画終了後の記録が {0} 件
未找到符合条件的互动|找不到符合條件的互動|No matching activity|条件に合う反応がありません
正在读取弹幕与互动|正在讀取彈幕及互動|Reading comments and activity|コメントと反応を読み込み中
没有这类记录|沒有此類記錄|No activity of this type|この種類の記録はありません
请选择对应录像|請選擇相關錄影|Choose the matching recording|対応する録画を選択してください
还没播到第一条|尚未播到第一項記錄|The first item hasn't played yet|最初の反応まで再生されていません
试试其他关键词或互动类型|試用其他關鍵字或互動類型|Try other keywords or activity types|別のキーワードや種類をお試しください
就绪后会随播放进度显示|準備好後會跟隨播放進度顯示|Activity will appear with playback when ready|読み込み後、再生位置に合わせて表示されます
这段录像暂无可显示的互动|這段錄影暫無可顯示的互動|This recording has no activity to show|この録画に表示できる反応はありません
试试其他分类|試用其他分類|Try another category|別の種類を選んでください
试试其他分类，或选择另一份弹幕文件|試用其他分類，或選擇另一個彈幕檔案|Try another category or choose another comment file|別の種類やコメントファイルを選んでください
开始播放后就会出现|開始播放後便會顯示|Appears when playback starts|再生開始後に表示されます
第一条{0}在 {1}|第一項{0}在 {1}|First {0} at {1}|最初の{0}は {1}
第一条{0}在 {1}。|第一項{0}在 {1}。|First {0} at {1}.|最初の{0}は {1}。
互动|互動|activity|反応
匿名用户|匿名用戶|Anonymous|匿名ユーザー
未知|未知|Unknown|不明
观众|觀眾|Viewer|視聴者
表情|表情符號|Emote|絵文字
总督|總督|Governor|総督
提督|提督|Admiral|提督
舰长|艦長|Captain|艦長
房管|房管|Moderator|モデレーター
{0} {1}级|{0} {1}級|{0} Lv. {1}|{0} Lv.{1}
送出 {0} ×{1}|送出 {0} ×{1}|Sent {0} ×{1}|{0}を贈りました ×{1}
开通 {0} ×{1}|開通{0} ×{1}|{0} membership ×{1}|{0}に加入 ×{1}
辣条|辣條|Spicy Stick|辣条
小心心|小心心|Little Heart|小さなハート
粉丝团灯牌|粉絲團燈牌|Fan Club Light Sign|ファンクラブのライトボード
人气票|人氣票|Popularity Vote|人気投票券
小花花|小花花|Little Flower|小さな花
玫瑰|玫瑰|Rose|バラ
棒棒糖|棒棒糖|Lollipop|棒付きキャンディー
干杯|乾杯|Cheers|乾杯
牛哇牛哇|好犀利|Awesome|すごい！
礼物·{0}|禮物 · {0}|Gift · {0}|ギフト · {0}
送出|送出|Sent|送信
开通|開通|Joined|加入
个月|個月|mo.|か月
已复制|已複製|Copied|コピーしました
无法访问剪贴板，请长按文字复制|未能存取剪貼簿，請長按文字複製|Can't access the clipboard. Press and hold the text to copy it.|クリップボードにアクセスできません。テキストを長押ししてコピーしてください
复制正文|複製內容|Copy text|本文をコピー
复制 UID|複製 UID|Copy UID|UID をコピー
翻译正文|翻譯內容|Translate text|本文を翻訳
正在翻译|正在翻譯|Translating|翻訳中
重试翻译|重試翻譯|Retry translation|翻訳を再試行
翻译暂不可用|暫時未能翻譯|Translation unavailable|翻訳を利用できません
正在准备弹幕表情|正在準備彈幕表情符號|Preparing comment emotes|コメントの絵文字を準備中
先用文字播放|先以文字顯示|Play with text only|先にテキストで再生
重试缺失表情|重試缺少的表情符號|Retry missing emotes|未取得の絵文字を再取得
正在缓存表情 {0}|正在快取表情符號 {0}|Caching emotes {0}|絵文字をキャッシュ中 {0}
表情已就绪 {0} · 其余用文字|表情符號已備妥 {0} · 其餘以文字顯示|Emotes ready {0} · Others shown as text|絵文字の準備完了 {0} · 残りは文字で表示
表情已就绪 {0}|表情符號已備妥 {0}|Emotes ready {0}|絵文字の準備完了 {0}
叠层|疊加顯示|Overlays|オーバーレイ
画面叠层|畫面疊加顯示|Video overlays|画面オーバーレイ
选择要叠加的内容。字幕出现时，可在画面上直接拖动。|選擇要疊加顯示的內容。字幕顯示時，可直接在畫面上拖動。|Choose overlays to show. Drag subtitles on the video while they're visible.|表示する項目を選びます。字幕は表示中に画面上でドラッグできます。
弹幕置顶|彈幕置頂|Comment layer|コメントの重なり順
在互动卡片上方|在互動卡片上方|Above activity cards|反応カードの上
在字幕和互动卡片上方|在字幕及互動卡片上方|Above subtitles and activity cards|字幕と反応カードの上
对调 SC 和礼物区|互換 SC 及禮物區位置|Swap SC and gifts|SC とギフトの位置を入れ替える
左侧礼物 · 右侧 SC|左邊禮物 · 右邊 SC|Gifts left · SC right|左：ギフト · 右：SC
左侧 SC · 右侧礼物|左邊 SC · 右邊禮物|SC left · Gifts right|左：SC · 右：ギフト
恢复字幕位置|重設字幕位置|Reset subtitle position|字幕位置をリセット
字幕已恢复到底部居中|字幕已重設至底部中央|Subtitles reset to bottom center|字幕を下部中央に戻しました
恢复其他叠层默认值|重設其他疊加顯示選項|Reset other overlay settings|その他のオーバーレイ設定をリセット
弹幕字号|彈幕字型大小|Comment font size|コメントの文字サイズ
弹幕不透明度|彈幕不透明度|Comment opacity|コメントの不透明度
飞行速度|彈幕移動速度|Comment speed|コメントの流れる速さ
弹幕覆盖画面|彈幕覆蓋範圍|Comment coverage|コメントの表示範囲
弹幕轨道密度|彈幕行距密度|Comment lane density|コメント行の密度
弹幕描边|彈幕文字外框|Comment outline|コメントの縁取り
互动延后|互動延遲|Activity delay|反応の遅延
互动卡片大小（SC、礼物 / 上舰）|互動卡片大小（SC、禮物／上艦）|Activity card size (SC, gifts, memberships)|反応カードのサイズ（SC・ギフト・メンバーシップ）
SC 距画面上边缘|SC 與畫面頂部的距離|SC top margin|SC の上余白
SC 距画面侧边缘|SC 與畫面側邊的距離|SC side margin|SC の横余白
礼物 / 上舰距画面下边缘|禮物／上艦與畫面底部的距離|Gift & membership bottom margin|ギフト・メンバーシップの下余白
礼物 / 上舰距画面侧边缘|禮物／上艦與畫面側邊的距離|Gift & membership side margin|ギフト・メンバーシップの横余白
字幕字号|字幕字型大小|Subtitle font size|字幕の文字サイズ
字幕底色浓度|字幕背景不透明度|Subtitle background opacity|字幕背景の不透明度
字幕延后|字幕延遲|Subtitle delay|字幕の遅延
字幕颜色|字幕顏色|Subtitle color|字幕の色
字幕颜色：|字幕顏色：|Subtitle color:|字幕の色：
白色|白色|White|白
黄色|黃色|Yellow|黄色
粉色|粉紅色|Pink|ピンク
浅蓝|淺藍色|Light blue|水色
浅绿|淺綠色|Light green|薄緑
黑色|黑色|Black|黒
红|紅|Red|赤
绿|綠|Green|緑
蓝|藍|Blue|青
十六进制色值|十六進制色碼|Hex color|16 進数カラー
请输入 3 位或 6 位十六进制色值，例如 #ffaa33|請輸入 3 或 6 位十六進制色碼，例如 #ffaa33|Enter a 3- or 6-digit hex color, e.g. #ffaa33|3 桁または 6 桁の 16 進数カラーを入力してください（例：#ffaa33）
主题外观|主題外觀|Appearance|外観
外观|外觀|Appearance|外観
深色外观|深色外觀|Dark appearance|ダーク表示
浅色外观|淺色外觀|Light appearance|ライト表示
◐  跟随系统|◐  跟隨系統|◐  System|◐  システム
☀  浅色|☀  淺色|☀  Light|☀  ライト
🌙  深色|🌙  深色|🌙  Dark|🌙  ダーク
同步（0 秒）|同步（0 秒）|In sync (0 s)|同期（0 秒）
提前 {0} 秒|提早 {0} 秒|{0} s early|{0} 秒早く
延后 {0} 秒|延遲 {0} 秒|{0} s late|{0} 秒遅く
秒|秒|seconds|秒
解锁修改|解鎖以修改|Unlock to edit|ロックを解除
归零|歸零|Reset to zero|ゼロに戻す
保存修改|儲存變更|Save changes|変更を保存
确认应用|確認套用|Confirm changes|適用を確認
当前录像的这条字幕|這段錄影的字幕|Subtitles for this recording|この録画の字幕
所有录像的互动|所有錄影的互動|Activity for all recordings|すべての録画の反応
已锁定。打开录像并载入字幕后可调整。|已鎖定。開啟錄影並載入字幕後可調整。|Locked. Open a recording and load subtitles to adjust.|ロック中。録画を開いて字幕を読み込むと調整できます
已锁定 · {0}|已鎖定 · {0}|Locked · {0}|ロック中 · {0}
当前为{0}，待保存为{1}|目前為{0}，將儲存為{1}|Current: {0} · New: {1}|現在：{0} · 変更後：{1}
确认将{0}从{1}改为{2}|確認將{0}由{1}改為{2}|Change {0} from {1} to {2}?|{0}を{1}から{2}に変更しますか？
非跟随时显示全部记录|停止跟隨時顯示所有記錄|Show all activity while browsing|連動停止中にすべて表示
显示表情缓存结果|顯示表情符號快取結果|Show emote cache status|絵文字キャッシュの状態を表示
设置同时应用于本地和在线播放。创建压制任务时会保存当前样式，可单独勾选要写入成片的内容。|設定同時適用於本機及網上播放。建立壓製工作時會儲存目前樣式，你亦可逐項選擇要寫入成品的內容。|These settings apply to local and online playback. New export jobs use the current style. Choose which items to burn into each export.|設定はローカル・オンライン再生の両方に適用されます。書き出し作成時のスタイルが保存され、焼き込む項目を選べます。
全局字体|全域字型|App font|アプリのフォント
字幕字体|字幕字型|Subtitle font|字幕のフォント
弹幕字体|彈幕字型|Comment font|コメントのフォント
系统默认|系統預設|System default|システム既定
衬线体|襯線體|Serif|セリフ体
等宽体|等寬體|Monospace|等幅
跟随全局|跟隨全域設定|Use app font|アプリのフォントを使用
从文件导入…|從檔案匯入…|Import from file…|ファイルから取り込む…
加载失败，请选择有效的 TTF 或 OTF 字体。|未能載入，請選取有效的 TTF 或 OTF 字型。|Couldn't load the font. Choose a valid TTF or OTF.|読み込めませんでした。有効な TTF または OTF を選択してください
请在 Android 应用中导入本地 TTF 或 OTF 字体。|請在 Android 應用程式內匯入本機 TTF 或 OTF 字型。|Import local TTF or OTF fonts in the Android app.|Android アプリで端末内の TTF または OTF を取り込んでください
可导入本机 TTF 或 OTF 字体。字幕和弹幕可分别指定，也可跟随全局。|可匯入本機 TTF 或 OTF 字型。字幕及彈幕可各自指定字型，亦可跟隨全域設定。|Import local TTF or OTF fonts. Subtitles and comments can use separate fonts or the app font.|端末内の TTF・OTF を取り込めます。字幕とコメントは個別に指定するか、アプリのフォントを使用できます。
屏幕亮度与媒体音量|螢幕亮度與媒體音量|Brightness & media volume|画面の明るさとメディア音量
亮度|亮度|Brightness|明るさ
音量|音量|Volume|音量
媒体音量|媒體音量|Media volume|メディア音量
固定|固定|Fixed|固定
当前不可调节|目前無法調校|Can't adjust right now|現在は調整できません
{0}，当前设备音量固定|{0}，裝置音量目前已固定|{0}, device volume is fixed|{0}、端末の音量は固定されています
播放设置|播放設定|Playback settings|再生設定
视频解码方式|影片解碼方式|Video decoder|動画デコーダー
WebView 播放|WebView 播放|WebView playback|WebView 再生
当前使用 WebView 播放|目前使用 WebView 播放|Currently using WebView|WebView で再生中
当前使用系统解码|目前使用系統解碼|Currently using the Android system decoder|システムデコーダーを使用中
当前使用软件解码|目前使用軟件解碼|Currently using software decoding|ソフトウェアデコードを使用中
播放失败，可改用其他解码方式|播放失敗，可試用其他解碼方式|Playback failed. Try another decoder.|再生できません。他のデコーダーを選んでください。
此录像当前使用 WebView 播放|這段錄影目前使用 WebView 播放|This recording is playing through WebView|この録画は WebView で再生します
正在切换播放模式|正在切換播放模式|Switching playback mode|再生モードを切り替え中
系统解码|系統解碼|System decoder|システムデコーダー
遇到黑屏或只有声音时，切换到 Android 播放器。|如遇黑畫面或只有聲音，可切換至 Android 播放器。|Switch to the Android player if the screen stays black or you only hear audio.|画面が真っ暗、または音声だけが聞こえる場合に Android のプレーヤーに切り替えます。
系统解码无法显示这段录像的画面。请检查设备是否支持该视频编码。|系統解碼無法顯示這段錄影的畫面。請查看裝置是否支援此影片編碼。|The system decoder couldn't display this recording. Check whether your device supports its video codec.|システムデコーダーで映像を表示できませんでした。端末がこの動画コーデックに対応しているか確認してください。
正在切换到系统解码…|正在切換至系統解碼…|Switching to the system decoder…|システムデコーダーに切り替え中…
正在启用软件解码…|正在啟用軟件解碼…|Starting software decoding…|ソフトウェアデコードを開始しています…
软件解码无法显示这段录像的画面。|軟件解碼無法顯示這段錄影的畫面。|Software decoding couldn't display this recording.|ソフトウェアデコードで映像を表示できませんでした。
软件解码使用 FFmpeg（LGPL 2.1 或以上）和 dav1d（BSD 两条款许可）。|軟件解碼採用 FFmpeg（LGPL 2.1 或以上）及 dav1d（BSD 雙條款授權）。|Software decoding uses FFmpeg (LGPL 2.1 or later) and dav1d (BSD 2-Clause).|ソフトウェアデコードには FFmpeg（LGPL 2.1 以降）と dav1d（BSD 2条項）を使用しています。
播放设置 · 后台/小窗|播放設定 · 背景聆聽／小視窗|Playback settings · Background / PiP|再生設定 · バックグラウンド／小窓
后台 / 小窗|背景聆聽／小視窗|Background / PiP|BG／小窓
亮度、媒体音量、后台听音与小窗播放|亮度、媒體音量、背景聆聽及小視窗播放|Brightness, volume, background audio, and picture-in-picture|明るさ・メディア音量・バックグラウンド音声・小窓
后台听音与小窗播放|背景聆聽及小視窗播放|Background audio & picture-in-picture|バックグラウンド音声とピクチャー イン ピクチャー
后台与小窗播放|背景聆聽及小視窗播放|Background playback & PiP|バックグラウンド再生と小窓
后台听音|背景聆聽|Background audio|バックグラウンド音声
后台听音中|背景聆聽中|Background audio on|バックグラウンド再生中
小窗播放|小視窗播放|Picture-in-picture|ピクチャー イン ピクチャー
回到桌面继续听，可从播放通知暂停或返回。|返回主畫面後可繼續聆聽，亦可透過播放通知暫停或返回。|Keep listening on the home screen. Use the playback notification to pause or return.|ホーム画面でも音声が続きます。再生通知から一時停止やアプリへの復帰ができます。
在其他应用上方观看视频和叠层。|在其他應用程式上方觀看影片及疊加內容。|Watch video with overlays above other apps.|他のアプリの上に動画とオーバーレイを表示します。
退出后台播放模式|結束背景播放|Exit background playback|バックグラウンド再生を終了
回到普通播放，离开应用时暂停。|返回一般播放，離開應用程式時會暫停。|Return to normal playback and pause when you leave the app.|通常再生に戻り、アプリを離れると一時停止します。
正在连接后台听音…|正在連接背景聆聽…|Connecting background audio…|バックグラウンド音声に接続中…
正在读取纯音频…|正在讀取純音訊…|Reading audio only…|音声のみ読み込み中…
正在预缓冲音频…|正在預先緩衝音訊…|Buffering audio…|音声をバッファリング中…
正在接续播放进度…|正在恢復播放進度…|Restoring playback position…|再生位置を復元中…
正在启动后台听音…|正在啟動背景聆聽…|Starting background audio…|バックグラウンド音声を開始中…
正在退出后台听音…|正在結束背景聆聽…|Exiting background audio…|バックグラウンド音声を終了中…
正在退出后台听音|正在結束背景聆聽|Exiting background audio|バックグラウンド音声を終了中
正在准备后台听音，点击取消|正在準備背景聆聽，撳一下取消|Preparing background audio. Tap to cancel.|バックグラウンド音声を準備中。タップでキャンセル
正在准备播放，点击取消|正在準備播放，撳一下取消|Preparing playback. Tap to cancel.|再生を準備中。タップでキャンセル
正在切换听音…|正在切換至背景聆聽…|Switching to background audio…|バックグラウンド音声に切り替え中…
请先打开可播放的录像|請先開啟可播放的錄影|Open a playable recording first|先に再生できる録画を開いてください
暂时无法开启后台听音，已返回视频播放器|暫時未能啟動背景聆聽，已返回影片播放器|Background audio couldn't start. The video player has resumed.|バックグラウンド音声を開始できず、動画再生に戻りました
系统暂时无法进入小窗，请检查画中画权限|系統暫時未能開啟小視窗，請檢查畫中畫權限|Can't open picture-in-picture. Check its system permission.|小窓を開けません。ピクチャー イン ピクチャーの権限を確認してください
这段录像暂时无法定位到听音进度，可拖动进度条继续播放|這段錄影暫時未能跳至背景聆聽的位置，可拖動進度列繼續播放|Couldn't restore the audio position. Use the seek bar to continue.|音声の再生位置を復元できませんでした。シークバーで移動して続けてください
此设备当前不支持系统画中画，可选择后台听音。|此裝置目前不支援系統畫中畫，可使用背景聆聽。|Picture-in-picture is unavailable on this device. Background audio is available.|この端末では小窓を使用できません。バックグラウンド音声は利用できます
实际 {0}×，所选 {1}×|實際 {0}×，已選 {1}×|Actual {0}×, selected {1}×|実際 {0} 倍、選択 {1} 倍
播放速度可填 0.25 到 4 之间的数字|播放速度請輸入 0.25 至 4 之間的數字|Enter a playback speed between 0.25 and 4|再生速度は 0.25～4 の数値を入力してください
这台设备不支持这个播放速度|此裝置不支援這個播放速度|This device doesn't support that playback speed|この端末ではその再生速度に対応していません
自定义倍速，0.25 到 4|自訂播放速度，0.25 至 4|Custom speed, 0.25 to 4|カスタム速度（0.25～4）
自定义倍速|自訂播放速度|Custom speed|カスタム速度
高倍速流畅优先|高速播放優先保持流暢|Smooth high-speed playback|高速再生の滑らかさを優先
超过 2× 且连续卡顿时，每次下调 0.1×，最低 2×。关闭后保持所选倍速。|超過 2× 而且持續窒礙時，每次降低 0.1×，最低 2×。關閉後會維持所選速度。|If playback above 2× repeatedly stalls, reduce speed by 0.1× at a time, down to 2×. Turn off to keep the selected speed.|2 倍を超える再生で停止が続く場合、2 倍を下限として 0.1 倍ずつ下げます。オフにすると選択した速度を維持します。
所选 {0}×，当前 {1} · 缓冲停顿 {2} 次|已選 {0}×，目前 {1} · 緩衝停頓 {2} 次|Selected {0}×, current {1} · {2} stalls|選択 {0} 倍、現在 {1} · バッファ停止 {2} 回
{0}× · 缓冲停顿 {1} 次|{0}× · 緩衝停頓 {1} 次|{0}× · Buffering stalls: {1}|{0} 倍 · バッファ停止 {1} 回
上次停顿时已缓冲 {0} 秒录像|上次停頓時已緩衝 {0} 秒影片|At last stall: {0} s buffered|前回停止時のバッファ：{0} 秒
播放器报告丢帧 {0}|播放器回報丟失 {0} 幀|Dropped frames reported: {0}|プレーヤーの報告：{0} フレーム落ち
卡顿时降低了倍速，当前 {0}×|播放停頓時已降低速度，目前為 {0}×|Playback slowed after stalling. Current speed: {0}×.|停止が続いたため、再生速度を {0} 倍にしました
正在读取|正在讀取|Reading|読み込み中
读取中|讀取中|Loading|読み込み中
读取中…|讀取中…|Loading…|読み込み中…
正在重新连接|正在重新連線|Reconnecting|再接続中
正在重新连接…|正在重新連線…|Reconnecting…|再接続中…
正在重新连接这段录像…|正在重新連接這段錄影…|Reconnecting to this recording…|この録画に再接続中…
未取得录像地址|未取得錄影網址|Couldn't get the recording URL|録画の URL を取得できませんでした
重试连接失败。|重新連線失敗。|Reconnection failed.|再接続できませんでした
请再试一次。|請再試一次。|Try again.|もう一度お試しください
已释放预览解码器，供压制任务使用|已釋放預覽解碼器，供壓製工作使用|Preview decoder freed for export|書き出しのためプレビュー用デコーダーを解放しました
恢复预览|恢復預覽|Resume preview|プレビューを再開
正在读取弹幕，完成后自动播放|正在讀取彈幕，完成後會自動播放|Reading comments. Playback will start automatically.|コメントの読み込み後、自動で再生します
正在准备弹幕，完成后播放|正在準備彈幕，完成後播放|Preparing comments before playback|コメントを準備してから再生します
正在载入录像…|正在載入錄影…|Loading recording…|録画を読み込み中…
播放失败，请检查视频编码或重新选择录像|播放失敗，請檢查影片編碼或重新選擇錄影|Playback failed. Check the video codec or choose a different recording.|再生できませんでした。動画のコーデックを確認するか、別の録画を選択してください
在线录像读取失败。可从中断处重试，或返回列表下载后播放。|未能讀取網上錄影。可在中斷位置重試，或返回清單下載後播放。|Couldn't stream this recording. Retry from where playback stopped, or return to the list and download it.|録画をストリーミングできませんでした。中断位置から再試行するか、一覧でダウンロードしてから再生してください。
已读取录像信息，但系统播放器未能播放音视频。请检查声音输出设备后重试，并确认手机支持这段录像的编码。|已讀取錄影資料，但系統播放器未能播放影音。請檢查音訊輸出裝置後重試，並確認手機支援這段錄影的編碼。|The system player couldn't start the video or audio. Check the audio output and whether this device supports the recording's codecs.|システムプレーヤーで映像・音声を再生できませんでした。音声出力と端末が録画のコーデックに対応しているかを確認してください。
这段录像无法播放，请确认设备支持录像的编码，或通过「打开文件」选择其他录像。|無法播放這段錄影，請確認裝置支援錄影的編碼，或撳「開啟檔案」選擇另一段錄影。|Can't play this recording. Check codec support or choose another recording with Open files.|この録画を再生できません。コーデックの対応状況を確認するか、「ファイルを開く」で別の録画を選択してください。
这条记录在所选录像的片尾之后，请核对录像分段。|這項記錄在所選錄影結束之後，請核對錄影分段。|This item is after the end of the selected recording. Check that you have the correct part.|この記録は選択した録画の終了後にあります。録画のパートを確認してください。
录像与配套文件时长|錄影與彈幕、字幕的長度|Recording, comment and subtitle lengths|録画・コメント・字幕の長さ
录像长 {0}。|錄影全長 {0}。|Recording length: {0}.|録画の長さは {0} です。
互动记录到 {0}，其中 {1} 条在片尾之后。|最後一項互動記錄在 {0}，共有 {1} 項在錄影結束後。|The last interaction is at {0}. Interactions after the recording ends: {1}.|最後のコメント・ギフトなどの記録は {0} で、録画終了後に {1} 件あります。
字幕记录到 {0}。|最後一段字幕在 {0} 結束。|The last subtitle ends at {0}.|最後の字幕は {0} で終わります。
播放和成片以录像时长为准，请核对是否还有其他分段。|播放及壓製均以錄影時長為準，請查看是否另有分段。|Playback and exports use the recording's length. Check for other parts.|再生・書き出しは録画の長さに従います。ほかのパートがないか確認してください。
（来自本段同名互动）|（來自此段錄影中的同名用戶）|(from activity with the same username)|（同名のユーザーの記録から）
{0} · 片尾后，仅可查看记录|{0} · 錄影結束後，只可查看記錄|{0} · After recording, view only|{0} · 録画終了後、表示のみ
{0} 条|{0} 項|{0} items|{0} 件
{0} 条，跳过 {1} 条无效记录|{0} 項，略過 {1} 項無效記錄|{0} items, skipped {1} invalid records|{0} 件、無効な記録を {1} 件スキップ
已载入|已載入|Loaded|読み込み完了
已载入{0}|已載入{0}|Loaded {0}|読み込み完了：{0}
互动 {0}|互動 {0}|Activity {0}|反応 {0}
字幕 {0}|字幕 {0}|Subtitles {0}|字幕 {0}
文件格式无法识别|無法辨認檔案格式|Unrecognized file format|未対応のファイル形式です
无法读取所选文件|未能讀取所選檔案|Couldn't read the selected file|選択したファイルを読み込めませんでした
每次最多载入一段录像、一份弹幕和一份字幕|每次最多只可載入一段錄影、一個彈幕檔及一個字幕檔|Load at most one recording, one comment file, and one subtitle file at a time|録画・コメント・字幕は一度に各 1 ファイルまで読み込めます
请选择本机可以播放的录像文件|請選擇裝置可播放的錄影檔|Choose a recording this device can play|この端末で再生できる録画を選択してください
弹幕请选择 JSONL 或 XML 文件|彈幕請選用 JSONL 或 XML 檔案|Choose a JSONL or XML comment file|コメントには JSONL または XML を選択してください
字幕请选择 VTT 或 SRT 文件|字幕請選用 VTT 或 SRT 檔案|Choose a VTT or SRT subtitle file|字幕には VTT または SRT を選択してください
每次请选择一段录像，搭配一份 JSONL 或 XML 和一份 VTT 或 SRT|每次請選擇一段錄影，以及各一個 JSONL 或 XML 彈幕檔及 VTT 或 SRT 字幕檔|Choose one recording with one JSONL or XML and one VTT or SRT at a time|録画 1 本に対し、JSONL・XML と VTT・SRT を各 1 ファイル選択してください
正在本机准备 FLV|正在裝置上準備 FLV|Preparing FLV on this device|端末で FLV を準備中
正在本机准备 {0}，完成后即可播放。|正在裝置上準備 {0}，完成後即可播放。|Preparing {0}. Playback will be available when it’s ready.|{0} を準備中。完了後に再生できます。
请通过安卓版的文件选择器重新打开这份录像。|請用 Android 的檔案選擇器重新開啟這段錄影。|Reopen this recording with the Android file picker.|Android のファイル選択画面からこの録画を開き直してください。
无法打开准备好的录像，请重试。|無法開啟已準備好的錄影，請再試一次。|Couldn’t open the prepared recording. Try again.|準備した録画を開けませんでした。もう一度お試しください。
站源弹幕|錄播站彈幕|Server comments|サーバーのコメント
站源字幕|錄播站字幕|Server subtitles|サーバーの字幕
已下载文件暂不可用，请重新下载。|暫時無法使用已下載的檔案，請重新下載。|The downloaded file is unavailable. Download it again.|ダウンロードしたファイルを利用できません。ダウンロードし直してください
已下载弹幕|已下載彈幕|Downloaded comments|ダウンロード済みのコメント
已下载字幕|已下載字幕|Downloaded subtitles|ダウンロード済みの字幕
未读到 Bilirec 弹幕记录，请选择 JSONL 或 XML 文件。|未讀到 Bilirec 彈幕記錄，請選用 JSONL 或 XML 檔案。|No Bilirec comments found. Choose a JSONL or XML file.|Bilirec のコメントがありません。JSONL または XML を選択してください
请选择不含 DTD 的录播弹幕 XML。|請選擇沒有 DTD 的錄播彈幕 XML。|Choose a comment XML file without a DTD.|DTD を含まないコメント XML を選択してください
弹幕 XML 不完整或格式有误。|彈幕 XML 不完整或格式有誤。|The comment XML is incomplete or invalid.|コメントの XML が不完全か、形式が正しくありません
文件缺少 Bilirec 弹幕 XML 的 i 根节点。|檔案欠缺 Bilirec 彈幕 XML 的 i 根節點。|The Bilirec comment XML is missing its root i element.|Bilirec コメント XML のルート要素 i がありません
弹幕 XML 中没有有效的互动记录。|彈幕 XML 內沒有有效的互動記錄。|The comment XML has no valid activity.|コメント XML に有効な反応の記録がありません
弹幕文件为空。|彈幕檔案沒有內容。|The comment file is empty.|コメントファイルが空です
字幕文件为空。|字幕檔案沒有內容。|The subtitle file is empty.|字幕ファイルが空です
未读到有效字幕，请选择 WebVTT 或 SRT 文件。|未讀到有效字幕，請選擇 WebVTT 或 SRT 檔案。|No valid subtitles found. Choose a WebVTT or SRT file.|有効な字幕がありません。WebVTT または SRT を選択してください
当前字幕：已加载|目前字幕：已載入|Subtitles: Loaded|字幕：読み込み済み
关于 Bilirec 播放器|關於 Bilirec 播放器|About Bilirec Player|Bilirec Player について
独立 Android 录播播放器。可回放本地录像或连接 Bilirec 站源，也可将互动和字幕叠加到视频中导出。|獨立開發的 Android 錄播播放器。可重溫本機錄影、連接 Bilirec 錄播站，亦可把互動及字幕疊加到影片後匯出。|An independent Android recording player. Play local recordings, connect to Bilirec servers, and export videos with activity and subtitles.|独立開発の Android 用録画プレーヤーです。端末の録画を再生したり、Bilirec サーバーに接続したり、反応や字幕を焼き込んだ動画を書き出したりできます。
感谢 Bilirec 的作者 Eric Lam（GitHub @eric2788）和所有贡献者。|感謝 Bilirec 作者 Eric Lam（GitHub @eric2788）及所有貢獻者。|Thanks to Bilirec author Eric Lam (GitHub @eric2788) and all contributors.|Bilirec の作者 Eric Lam（GitHub @eric2788）とすべてのコントリビューターに感謝します。
录像和互动内容由各录播站提供。请遵守录播站的访问和转载规则，取得相应授权后再分享压制成片。|錄影及互動內容由各錄播站提供。請遵守各站的存取及轉載規則，獲得授權後才分享壓製成品。|Each server provides its own recordings and activity. Follow the server's rules and obtain permission before sharing exported videos.|録画や反応は各サーバーが提供します。サーバーの利用・転載ルールに従い、書き出した動画を共有する前に許可を得てください。
Bilirec 源码与 MIT 许可|Bilirec 原始碼及 MIT 授權|Bilirec source & MIT license|Bilirec ソースコード・MIT ライセンス
源码与许可|原始碼及授權|Source & license|ソース・ライセンス
Bilirec 官方文档|Bilirec 官方文件|Bilirec documentation|Bilirec 公式ドキュメント
官方文档|官方文件|Documentation|公式ドキュメント
尚未配置录播站|尚未設定錄播站|No recording server configured|録画サーバーが未設定です
请输入 Bilirec 后端地址。只填数字 IP 或 localhost 时默认用 HTTP 8080 端口。需要登录的站源可填写账号和密码。|請輸入 Bilirec 後端網址。只填數字 IP 或 localhost 時，預設使用 HTTP 連接埠 8080。需要登入的錄播站可填寫帳戶及密碼。|Enter the Bilirec server address. An IP address or localhost alone uses HTTP on port 8080. Enter your username and password if the server requires them.|Bilirec サーバーのアドレスを入力してください。IP アドレスまたは localhost だけを入力すると、HTTP のポート 8080 に接続します。ログインが必要な場合はユーザー名とパスワードも入力してください。
主播名或完整文件夹（可选）|主播名稱或完整資料夾路徑（選填）|Streamer or full folder path (optional)|配信者名またはフォルダーのパス（任意）
主播文件夹|主播資料夾|Streamer folder|配信者フォルダー
更换站源|切換錄播站|Change server|サーバーを変更
收起设置|收起設定|Hide settings|設定を閉じる
公开站源会自动使用该站提供的只读访客连接。|公開錄播站會自動使用網站提供的唯讀訪客連線。|Public servers use the read-only guest connection provided by the server.|公開サーバーではサーバーが提供する読み取り専用のゲスト接続を使います。
填写站点的 Bilirec 后端 API 地址。密码使用 Android 密钥库加密后保存在本机。|請輸入 Bilirec 網站的後端 API 網址。密碼會透過 Android 金鑰庫加密並儲存在裝置上。|Enter the Bilirec API address. Passwords are encrypted on this device with Android Keystore.|Bilirec サーバーの API アドレスを入力します。パスワードは Android Keystore で暗号化し、端末に保存します。
录播站 API 地址|錄播站 API 網址|Recording server API address|録画サーバーの API アドレス
录播站账号|錄播站帳戶|Server username|サーバーのアカウント名
录播站密码|錄播站密碼|Server password|サーバーのパスワード
公开站留空|公開錄播站可留空|Leave blank for public servers|公開サーバーの場合は空欄
保存并连接|儲存並連線|Save and connect|保存して接続
重新连接|重新連線|Reconnect|再接続
最新一天|最新一日|Latest date|最新の日付
刷新|重新整理|Refresh|更新
上个月|上個月|Previous month|前の月
下个月|下個月|Next month|次の月
跳到指定年月|跳至指定年份及月份|Jump to month|指定の年月へ移動
有录像的日期|有錄影的日期|Dates with recordings|録画がある日
已保存，留空继续使用|已儲存，留空以繼續使用|Saved, leave blank to keep|保存済み、空欄で維持
正在连接，先显示上次读取的录像日历…|正在連線，暫時顯示上次讀取的錄影月曆…|Connecting. Showing the last loaded recording calendar…|接続中。前回読み込んだ録画カレンダーを表示しています…
正在连接录播站…|正在連接錄播站…|Connecting to recording server…|録画サーバーに接続中…
正在查看上次同步的录像日历。已下载录像可本地播放，重新连接后也可在线播放。|正在查看上次同步的錄影月曆。已下載錄影可在本機播放，重新連線後亦可在網上播放。|Showing the last synced calendar. Play downloaded recordings now, or reconnect to stream.|前回同期したカレンダーを表示しています。ダウンロード済みの録画は端末で再生でき、再接続後はオンライン再生もできます。
{0}。当前显示上次同步的日历，已下载录像可直接本地播放。|{0}。目前顯示上次同步的月曆，已下載錄影可直接在本機播放。|{0}. Showing the last synced calendar. Downloaded recordings can play offline.|{0}。前回同期したカレンダーを表示しています。ダウンロード済みの録画はオフラインで再生できます。
{0}。可重新连接或更换站源。|{0}。可重新連線或切換錄播站。|{0}. Reconnect or change servers.|{0}。再接続するか、サーバーを変更してください。
这个地址使用 HTTP，密码将以明文传输。继续连接？|這個網址使用 HTTP，密碼會以明文傳送。要繼續連線嗎？|This address uses HTTP. Your password will be sent unencrypted. Connect anyway?|このアドレスは HTTP を使用するため、パスワードが暗号化されずに送信されます。接続しますか？
请输入有效的录播站地址|請輸入有效的錄播站網址|Enter a valid recording server address.|有効な録画サーバーのアドレスを入力してください。
公网域名请使用 HTTPS。数字 IP 加端口可使用 HTTP|公網域名請使用 HTTPS。直接輸入 IP 位址和連接埠可使用 HTTP。|Use HTTPS for public domain names. An IP address with a port can use HTTP.|公開ドメインには HTTPS を使用してください。IP アドレスとポートを指定する場合は HTTP でも接続できます。
这个局域网地址使用 HTTP，密码会通过局域网明文传输。继续连接？|這個區域網絡網址使用 HTTP，密碼會在區域網絡上以明文傳送。繼續連線？|This local network address uses HTTP. Your password will be sent unencrypted over the local network. Connect?|このローカルネットワークのアドレスは HTTP を使用し、パスワードは平文で送信されます。接続しますか？
仅本地播放|只限本機播放|Offline playback only|端末でのみ再生可能
等待转换为 MP4|等待轉換為 MP4|Waiting for MP4 conversion|MP4 への変換待ち
等待 MP4|等待 MP4|Waiting for MP4|MP4 を待機中
录制中|錄製中|Recording now|録画中
第 {0} 段|第 {0} 段|Part {0}|パート {0}
开录时间：{0}|開始錄製時間：{0}|Recording started: {0}|録画開始：{0}
{0} 年 {1} 月|{0} 年 {1} 月|{1}/{0}|{0} 年 {1} 月
本月有录像 {0} 天|本月有 {0} 日有錄影|{0} days with recordings this month|今月は {0} 日分の録画があります
{0}段|{0} 段|{0} parts|{0} パート
{0} 段录播|{0} 段錄影|{0} recordings|{0} 件の録画
无录像|沒有錄影|No recording|録画なし
{0}月{1}日，{2}，今天|{0}月{1}日，{2}，今日|Today ({0}/{1}), {2}|本日（{0}月{1}日）、{2}
{0}月{1}日，{2}|{0}月{1}日，{2}|{0}/{1}, {2}|{0}月{1}日、{2}
{0} 月 {1} 日 · {2}|{0} 月 {1} 日 · {2}|{0}/{1} · {2}|{0} 月 {1} 日 · {2}
未标注录制日期 · {0}|沒有標示錄製日期 · {0}|Recording date unspecified · {0}|録画日なし · {0}
这个月还没有录像|本月尚無錄影|No recordings this month|今月の録画はまだありません
仅 MP4 支持在线播放。录制完成的 FLV、fMP4 和 TS 可下载后本地播放。本页每 20 秒检查一次。|MP4 可網上播放。FLV、fMP4 及 TS 可在錄影完成後下載至裝置播放。此頁每 20 秒檢查一次。|Only MP4 recordings can be streamed. Download completed FLV, fMP4, or TS recordings to play them locally. This page checks every 20 seconds.|オンライン再生に対応しているのは MP4 のみです。録画済みの FLV・fMP4・TS は、ダウンロードして再生できます。20 秒ごとに更新します。
当天有多段录像，录制可能不完整。请按段号顺序观看。|當日有多段錄影，內容可能不完整。請按分段編號順序觀看。|The day has multiple parts and the recording may be incomplete. Watch the parts in order.|この日の録画は複数のパートに分かれており、一部欠けている可能性があります。番号順に視聴してください。
当天录像总时长不足 45 分钟，录制可能不完整。|當日錄影總時長不足 45 分鐘，內容可能不完整。|This day's recordings total under 45 minutes and might be incomplete.|この日の録画は合計 45 分未満で、一部欠けている可能性があります。
这个月尚未同步|本月尚未同步|Month not yet synced|この月はまだ同期されていません
请重新连接录播站，读取这个月的录像。|請重新連接錄播站，以讀取本月的錄影。|Reconnect to the recording server to load this month's recordings.|録画サーバーに再接続して、この月の録画を読み込んでください。
正在读取录像日历…|正在讀取錄影月曆…|Loading recording calendar…|録画カレンダーを読み込み中…
这个主播文件夹里还没有 MP4、FLV、fMP4 或 TS 录像。可以切换主播或录播站。|這個主播資料夾暫時沒有 MP4、FLV、fMP4 或 TS 錄影。可選擇其他主播或錄播站。|This folder has no MP4, FLV, fMP4, or TS recordings. Choose another streamer or server.|このフォルダーには MP4・FLV・fMP4・TS の録画がありません。配信者またはサーバーを変更してください。
请先保存当前填写的站源设置。|請先儲存目前的錄播站設定。|Save the server settings first.|先にサーバー設定を保存してください
正在缓冲视频并读取弹幕、字幕…|正在緩衝影片並讀取彈幕及字幕…|Buffering video and loading comments and subtitles…|動画をバッファリングし、コメントと字幕を読み込み中…
无法启动这个录像链接|未能開啟此錄影連結|Couldn't open this recording link|この録画リンクを開けませんでした
正在读取弹幕与字幕…|正在讀取彈幕及字幕…|Loading comments and subtitles…|コメントと字幕を読み込み中…
弹幕仍在读取。|仍在讀取彈幕。|Comments are still loading.|コメントを読み込んでいます
正在后台读取弹幕。|正在背景讀取彈幕。|Comments are loading in the background.|バックグラウンドでコメントを読み込み中
{0}暂不可用|暫時無法使用{0}|{0} unavailable|{0}を利用できません
站源返回了无法读取的结果|錄播站傳回了無法讀取的結果|The server returned an unreadable response|サーバーから読み込めない応答が返されました
请在安卓版内使用在线站源|請在 Android 應用程式內使用網上錄播站|Use online servers from the Android app|オンラインサーバーは Android アプリで利用してください
已取消|已取消|Cancelled|キャンセル済み
站源请求超时|連接錄播站逾時|Server request timed out|サーバーへの要求がタイムアウトしました
暂时无法打开安卓站源服务|暫時無法開啟 Android 錄播站服務|The Android server connection is unavailable|Android のサーバー接続を利用できません
已下载录像|已下載錄影|Downloaded recordings|ダウンロード済みの録画
下载到本地|下載至本機|Download|ダウンロード
已下载 · 本地播放|已下載 · 本機播放|Downloaded · Play offline|ダウンロード済み · 端末で再生
已下载 {0} · 本地播放|已下載 {0} · 本機播放|{0} downloaded · Play offline|{0} ダウンロード済み · 端末で再生
下载 {0} 到本地|下載 {0} 至本機|Download {0}|{0} をダウンロード
排队中 · 暂停|輪候中 · 暫停|Queued · Pause|待機中 · 一時停止
下载 {0} · 暂停|下載 {0} · 暫停|Download {0} · Pause|ダウンロード {0} · 一時停止
下载失败 · 重试|下載失敗 · 重試|Download failed · Retry|ダウンロード失敗 · 再試行
已暂停 · 继续下载|已暫停 · 繼續下載|Paused · Resume download|一時停止中 · ダウンロードを再開
暂停下载|暫停下載|Pause download|ダウンロードを一時停止
继续下载|繼續下載|Resume download|ダウンロードを再開
取消下载|取消下載|Cancel download|ダウンロードを中止
取消下载 {0}|取消下載 {0}|Cancel download {0}|{0} のダウンロードを中止
取消下载\n确定取消「{0}」的下载？将删除本次已下载的文件和下载记录。|取消下載\n確定取消下載「{0}」？此次已下載的檔案及下載記錄將會刪除。|Cancel download\nCancel downloading “{0}”? The downloaded files and this download entry will be removed.|ダウンロードを中止\n「{0}」のダウンロードを中止しますか？このダウンロードのファイルと履歴が削除されます。
确定取消「{0}」的下载？将删除本次已下载的文件和下载记录。|確定取消下載「{0}」？此次已下載的檔案及下載記錄將會刪除。|Cancel downloading “{0}”? The downloaded files and this download entry will be removed.|「{0}」のダウンロードを中止しますか？このダウンロードのファイルと履歴が削除されます。
下载已取消。|下載已取消。|Download cancelled.|ダウンロードを中止しました
确认取消|確定取消|Yes, cancel|中止する
保留任务|保留工作|Keep download|ダウンロードを保持
重查本地状态|重新檢查本機狀態|Check local status again|端末の状態を再確認
正在读取本地状态|正在讀取本機狀態|Checking local status|端末の状態を確認中
本地下载服务暂未响应|本機下載服務暫時沒有回應|The download service isn't responding|ダウンロードサービスが応答していません
已保存|已儲存|Saved|保存済み
有|有|Yes|あり
无|無|No|なし
暂未确认|暫未確認|Not yet confirmed|未確認
查询中…|查詢中…|Checking…|確認中…
弹幕：|彈幕：|Comments:|コメント：
字幕：|字幕：|Subtitles:|字幕：
弹幕：{0}　·　字幕：{1}|彈幕：{0} · 字幕：{1}|Comments: {0} · Subtitles: {1}|コメント：{0} · 字幕：{1}
录像已下载，弹幕文件无法解析|錄影已下載，但未能讀取彈幕檔案|Recording downloaded, but the comment file couldn't be read|録画をダウンロードしましたが、コメントファイルを読み込めませんでした
录像已下载，字幕文件无法解析|錄影已下載，但未能讀取字幕檔案|Recording downloaded, but the subtitle file couldn't be read|録画をダウンロードしましたが、字幕ファイルを読み込めませんでした
本地播放器尚未就绪|本機播放器尚未準備好|The local player isn't ready yet|ローカルプレーヤーはまだ準備中です
暂时无法打开已下载录像，请在本地页重试|暫時無法開啟已下載錄影，請在本機頁面重試|Couldn't open the download. Try again from the Local tab.|ダウンロード済みの録画を開けませんでした。ローカルタブで再試行してください
已加入下载队列|已加入下載佇列|Added to the download queue|ダウンロード待ちに追加しました
录像使用任务创建时的保存位置。配套弹幕和字幕可随录像在应用内打开。|錄影會儲存到建立工作時選用的位置。配套彈幕及字幕可在應用程式內隨錄影一併開啟。|Recordings save to the location selected when the job was created. Open matching comments and subtitles alongside each recording.|録画はダウンロード登録時の保存先に保存されます。関連するコメントと字幕は録画と一緒に開けます。
还没有本地下载。可以在在线播放列表选择「下载到本地」。|本機尚無下載項目。可在網上播放清單選擇「下載至本機」。|No downloads yet. Choose Download from the online recordings list.|ダウンロードはまだありません。オンライン録画一覧から「ダウンロード」を選択してください。
已下载 · {0}|已下載 · {0}|Downloaded · {0}|ダウンロード済み · {0}
正在下载 · {0}|正在下載 · {0}|Downloading · {0}|ダウンロード中 · {0}
已加入队列|已加入佇列|Queued|待機中
下载失败，可以重试|下載失敗，可重試|Download failed. You can try again.|ダウンロードに失敗しました。再試行できます
已暂停 · {0}|已暫停 · {0}|Paused · {0}|一時停止中 · {0}
已保存弹幕|已儲存彈幕|Comments saved|コメントを保存済み
该段无弹幕|這段錄影沒有彈幕|No comments for this part|このパートにコメントはありません
已保存字幕|已儲存字幕|Subtitles saved|字幕を保存済み
该段无字幕|這段錄影沒有字幕|No subtitles for this part|このパートに字幕はありません
打开录像|開啟錄影|Open recording|録画を開く
正在另存 · {0}|正在另存 · {0}|Saving a copy · {0}|コピーを保存中 · {0}
取消另存|取消另存|Cancel saving copy|コピーの保存をキャンセル
另存原片和配套文件|另存原片及配套檔案|Save a copy of the recording and companion files|録画と関連ファイルのコピーを保存
移除已下载录像|移除已下載錄影|Remove downloaded recording|ダウンロード済みの録画を削除
将移除「{0}」的下载文件、已缓存的配套文件和这条下载记录。|會移除「{0}」的下載檔案、快取的配套檔案及此下載記錄。|This removes the files for “{0}”, cached companion files, and this download entry.|「{0}」のダウンロードファイル、キャッシュ済みの関連ファイル、ダウンロード履歴を削除します。
录像已保存，可在本地页的「已下载录像」中播放或压制|錄影已儲存，可在本機頁面的「已下載錄影」播放或壓製|Recording saved. Play or export it from Downloaded recordings on the Local tab.|録画を保存しました。ローカルタブの「ダウンロード済みの録画」から再生・書き出しできます
下载失败。可在已下载录像中重试|下載失敗。可在「已下載錄影」重試|Download failed. Retry from Downloaded recordings.|ダウンロードに失敗しました。「ダウンロード済みの録画」から再試行できます
文件保存位置|檔案儲存位置|File locations|ファイルの保存先
新任务使用这里选定的位置。可选择手机存储或 SD 卡上的可写文件夹。|新工作會使用在此選擇的位置。可選用手機儲存空間或 SD 卡上的可寫入資料夾。|New jobs use the locations selected here. Choose a writable folder on the device or SD card.|新しい処理ではここで選択した保存先を使います。端末または SD カード上の書き込み可能なフォルダーを選択できます。
下载录像|下載錄影|Recording downloads|録画のダウンロード
压制成片|壓製成品|Video exports|書き出した動画
正在读取保存位置…|正在讀取儲存位置…|Loading file locations…|保存先を読み込み中…
选择文件夹|選擇資料夾|Choose folder|フォルダーを選択
选择{0}的保存文件夹|選擇{0}的儲存資料夾|Choose where to save {0}|{0}の保存フォルダーを選択
恢复默认|回復預設|Restore default|既定に戻す
恢复|回復|Restore|復元
恢复{0}的默认位置|回復{0}的預設位置|Restore the default location for {0}|{0}の保存先を既定に戻す
向上滑动查看更多|向上掃動以查看更多|Swipe up for more|上にスワイプして続きを表示
压制视频|壓製影片|Export video|動画を書き出す
所有的压制任务及记录总列表|壓製工作及記錄|Export history|書き出し履歴
所有的压制任务|所有壓製工作|All exports|すべての書き出し
同一文件夹里的录像、弹幕和字幕可以按文件名配对，也可以分别添加。如果系统文件管理器把类型显示为「BIN」，仍可按文件名选择。以 .jsonl 或 .xml 结尾的选「弹幕与互动」，以 .vtt 或 .srt 结尾的选「字幕」。|同一資料夾內的錄影、彈幕及字幕可按檔案名稱配對，亦可個別加入。即使系統檔案管理員把類型顯示為「BIN」，仍可按檔案名稱選擇。把 .jsonl 或 .xml 加到「彈幕及互動」，把 .vtt 或 .srt 加到「字幕」。|Recording, comment, and subtitle files in the same folder can be matched by name or added separately. If the file picker shows “BIN”, use the file name and extension. Add .jsonl or .xml under Comments & activity, and .vtt or .srt under Subtitles.|同じフォルダー内の録画・コメント・字幕は、ファイル名で照合するか、個別に追加できます。ファイル選択で「BIN」と表示された場合も、拡張子で選べます。.jsonl・.xml は「コメント・反応」、.vtt・.srt は「字幕」に追加してください。
已载入字幕 {0} 件|已載入 {0} 個字幕檔|Loaded {0} subtitle files|字幕ファイルを {0} 件読み込みました
已载入字幕 {0} 条|已載入 {0} 行字幕|Loaded {0} subtitle cues|字幕を {0} 件読み込みました
已载入互动 {0} 条|已載入 {0} 項互動|Loaded {0} activity items|反応を {0} 件読み込みました
已载入互动 {0} 条，跳过 {1} 条无效记录|已載入 {0} 項互動，略過 {1} 項無效記錄|Loaded {0} activity items and skipped {1} invalid entries|反応を {0} 件読み込み、無効な記録を {1} 件スキップしました
已载入互动 {0} 条 · 字幕 {1} 条|已載入 {0} 項互動 · {1} 行字幕|Loaded {0} activity items · {1} subtitle cues|反応 {0} 件・字幕 {1} 件を読み込みました
压制本地录像|壓製本機錄影|Export local recording|端末の録画を書き出す
压制设置|壓製設定|Export settings|書き出し設定
输出尺寸|輸出解像度|Output resolution|出力解像度
尽量保留原尺寸|盡量保留原來解像度|Keep source resolution when possible|可能な限り元の解像度
最大 {0}p|最高 {0}p|Up to {0}p|最大 {0}p
编码画质|編碼畫質|Encoding quality|エンコード画質
速度优先 · 最高 24 FPS|優先速度 · 最高 24 FPS|Faster · Up to 24 FPS|速度優先 · 最大 24 FPS
均衡 · 最高 30 FPS|均衡 · 最高 30 FPS|Balanced · Up to 30 FPS|バランス · 最大 30 FPS
高画质 · 最高 {0} FPS|高畫質 · 最高 {0} FPS|High quality · Up to {0} FPS|高画質 · 最大 {0} FPS
严格保留原尺寸和帧率|嚴格保留原來解像度及幀率|Keep exact source resolution and frame rate|元の解像度・フレームレートを維持
高画质帧率上限（FPS）|高畫質幀率上限（FPS）|High quality frame rate limit (FPS)|高画質のフレームレート上限（FPS）
高画质帧率上限|高畫質幀率上限|High quality frame rate limit|高画質のフレームレート上限
帧率上限可填 1 到 240 的整数|幀率上限請填寫 1 至 240 的整數|Enter a whole number from 1 to 240 FPS|フレームレート上限は 1～240 の整数を入力してください
视频码率|影片位元率|Video bitrate|動画ビットレート
自动|自動|Automatic|自動
手动设置|手動設定|Manual|手動
手动视频码率（Mbps）|手動設定影片位元率（Mbps）|Manual video bitrate (Mbps)|手動で設定する動画ビットレート（Mbps）
按实际输出分辨率、帧率和画质计算标准码率，再取 66% 作为目标。编码器支持时使用动态码率。|按實際輸出解像度、幀率及畫質計算標準位元率，再取 66% 為目標。編碼器支援時會使用可變位元率。|Targets 66% of the standard bitrate for the output resolution, frame rate, and quality. Uses variable bitrate when the encoder supports it.|出力解像度・フレームレート・画質に応じた標準ビットレートの 66% を目標にします。エンコーダーが対応していれば可変ビットレートを使います。
优先硬件加速，不支持原规格就停止|優先使用硬件加速。如不支援原有規格則停止。|Prefers hardware. Stops if source settings are unsupported.|ハードウェアを優先し、元の仕様に対応できなければ停止します。
优先硬件加速，可降分辨率或帧率|優先使用硬件加速，可降低解像度或幀率。|Prefers hardware. Resolution or frame rate may be reduced.|ハードウェアを優先し、解像度やフレームレートを下げる場合があります。
降低对其他软件的性能影响(效能模式)|減少對其他應用程式的效能影響（效能模式）|Reduce impact on other apps (efficiency mode)|他のアプリへの負荷を減らす（効率モード）
请输入 0.1 到 80 Mbps 的视频码率。|請輸入 0.1 至 80 Mbps 的影片位元率。|Enter a video bitrate from 0.1 to 80 Mbps.|動画ビットレートは 0.1～80 Mbps で入力してください
请先打开本地录像或已下载录像。|請先開啟本機或已下載的錄影。|Open a local or downloaded recording first.|先に端末内またはダウンロード済みの録画を開いてください
弹幕或字幕正在读取，请稍候。|正在讀取彈幕或字幕，請稍候。|Wait for comments or subtitles to finish loading.|コメントまたは字幕の読み込みが終わるまでお待ちください
锁屏压制时，建议在系统中允许本应用忽略电池优化，减少后台任务被暂停的机会。|如要在鎖定螢幕時繼續壓製，可在系統設定允許此應用程式略過電池最佳化，以減少背景工作被暫停的機會。|Allow this app to ignore battery optimization so Android is less likely to pause exports while the screen is locked.|画面ロック中の書き出しが Android に停止されにくくなるよう、バッテリーの最適化の対象外にできます。
去关闭电池优化|前往關閉電池最佳化|Open battery settings|バッテリー設定を開く
这段录像会加入队列，轮到时自动开始。|這段錄影會加入佇列，輪到時自動開始。|This recording will start automatically when it reaches the front of the queue.|キューの順番が来ると自動で開始します。
中断后可以从已完成的分段继续。|中斷後可由已完成的分段繼續。|Interrupted exports can resume from completed segments.|途中で中断した場合は、完了済みの区間から再開できます。
加入压制队列|加入壓製佇列|Queue export|キューに追加
开始压制|開始壓製|Start export|書き出しを開始
请在 Android 应用中启动压制。|請在 Android 應用程式內啟動壓製。|Start exports in the Android app.|Android アプリで書き出しを開始してください
正在准备弹幕表情，可等待缓存完成，或在弹幕区选择先用文字|正在準備彈幕表情符號，可等候快取完成，或在彈幕區選擇先以文字顯示|Emotes are loading. Wait for them, or select Play with text only in the comments panel.|絵文字を準備中です。読み込みを待つか、コメント欄で「先にテキストで再生」を選択してください
暂时无法读取压制队列，请重新打开任务列表。|暫時未能讀取壓製佇列，請重新開啟工作清單。|Couldn't load the export queue. Reopen the jobs list.|書き出し一覧を読み込めませんでした。一覧を開き直してください
等待压制|等待壓製|Queued|待機中
正在压制|正在壓製|Exporting|書き出し中
已暂停|已暫停|Paused|一時停止中
待导出|待儲存|Ready to save|保存待ち
正在保存|正在儲存|Saving|保存中
已导出|已匯出|Exported|書き出し済み
需重试|需要重試|Retry needed|再試行が必要
已中断|已中斷|Interrupted|中断
还没有压制任务。在本地播放页选好录像，再点击「压制视频」。|暫無壓製工作。在本機播放頁選擇錄影，再撳「壓製影片」。|No exports yet. Choose a recording on the Local tab, then tap Export video.|書き出しはまだありません。ローカルタブで録画を選び、「動画を書き出す」をタップしてください
当前任务|目前工作|Current export|現在の書き出し
等待处理|等待處理|Waiting|待機中
暂停与重试|暫停及重試|Paused & retries|一時停止・再試行
已完成|已完成|Completed|完了
当前任务 · {0}|目前工作 · {0}|Current exports · {0}|現在の書き出し · {0}
等待处理 · {0}|等待處理 · {0}|Waiting · {0}|待機中 · {0}
暂停与重试 · {0}|暫停及重試 · {0}|Paused & retries · {0}|一時停止・再試行 · {0}
已完成 · {0}|已完成 · {0}|Completed · {0}|完了 · {0}
正在准备|正在準備|Preparing|準備中
排队第 {0} 项|佇列第 {0} 項|Queue position {0}|待機順 {0}
任务|工作|Job|処理
已在任务列表中暂停。|已在工作清單暫停。|Paused from the jobs list.|書き出し一覧から一時停止しました
已通过通知栏暂停。|已透過通知列暫停。|Paused from the notification.|通知から一時停止しました
已达到 Android 后台压制时限，回到应用后可继续。|已達 Android 背景壓製時限，返回應用程式後可繼續。|Android's background export time limit was reached. Return to the app to resume.|Android のバックグラウンド書き出し時間の上限に達しました。アプリに戻ると再開できます
上次暂停的原因未知，可点「继续任务」。|上次暫停的原因不明，可撳「繼續工作」。|The previous pause reason is unknown. Tap Resume job to continue.|前回停止した理由は不明です。「再開」から続けてください
成片已保存到 {0} 目录内|壓製成品已儲存至 {0} 資料夾|Export saved in {0}|{0} に書き出した動画を保存しました
已保存到录像的第 {0}|已儲存至錄影的 {0} 位置|Saved through {0} of the recording|録画の {0} まで保存済み
编码详情|編碼詳情|Encoding details|エンコードの詳細
{0}× 实时|{0}× 即時速度|{0}× real time|リアルタイムの {0} 倍
{0}× 实时 · 剩余约 {1} 分钟|{0}× 即時速度 · 尚餘約 {1} 分鐘|{0}× real time · About {1} min left|リアルタイムの {0} 倍 · 残り約 {1} 分
硬件编码|硬件編碼|Hardware encoding|ハードウェアエンコード
软件编码|軟件編碼|Software encoding|ソフトウェアエンコード
硬件解码|硬件解碼|Hardware decoding|ハードウェアデコード
软件解码|軟件解碼|Software decoding|ソフトウェアデコード
GPU 合成|GPU 合成|GPU compositing|GPU 合成
CPU 合成|CPU 合成|CPU compositing|CPU 合成
并行送帧与写入|並行傳送畫格及寫入|Parallel frame submission and writing|フレーム転送・書き込みを並列処理
单路送帧与写入|依次傳送畫格及寫入|Sequential frame submission and writing|フレーム転送・書き込みを直列処理
动态码率|可變位元率|Variable bitrate|可変ビットレート
恒定码率|固定位元率|Constant bitrate|固定ビットレート
编码器默认模式|編碼器預設模式|Encoder default mode|エンコーダーの既定モード
原录像帧率未知|原有錄影的幀率不明|Source frame rate unknown|元の録画のフレームレートが不明
编码器尝试记录|編碼器嘗試記錄|Encoder attempts|エンコーダー試行履歴
系统编码器列表|系統編碼器清單|System encoder list|システムエンコーダー一覧
启动编码器|啟動編碼器|Start encoder|エンコーダーを起動
连接 GPU 合成|連接 GPU 合成|Connect GPU compositor|GPU 合成に接続
读取 YUV 输入|讀取 YUV 輸入|Read YUV input|YUV 入力を読み込み
启动解码器|啟動解碼器|Start decoder|デコーダーを起動
解码器运行|解碼器運作|Decoder runtime|デコーダーの動作
编码器运行|編碼器運作|Encoder runtime|エンコーダーの動作
分段帧数校验|核對分段幀數|Verify segment frame count|区間のフレーム数を確認
将同时删除应用内尚未导出的成片。|同時會刪除應用程式內尚未匯出的成品。|This also deletes the unsaved export from the app.|アプリ内の未保存の書き出し動画も削除されます
会清除这项任务的临时文件，已导出的文件仍可使用。|會清除此工作的暫存檔案，已匯出的檔案仍可使用。|Temporary job files will be removed. Exported files remain available.|この処理の一時ファイルを削除します。すでに書き出したファイルは残ります
清除压制任务记录|清除壓製工作記錄|Clear export job record|書き出し履歴を消去
清除「{0}」的压制记录？|清除「{0}」的壓製記錄？|Clear the export record for “{0}”?|「{0}」の書き出し履歴を消去しますか？
暂停任务|暫停工作|Pause job|一時停止
移出队列|移出佇列|Remove from queue|キューから取り除く
重新尝试|重新嘗試|Retry|再試行
继续任务|繼續工作|Resume job|再開
保存到下载目录|儲存至下載資料夾|Save to Downloads|ダウンロードに保存
选择保存文件夹|選擇儲存資料夾|Choose save folder|保存先フォルダーを選択
打开成片|開啟壓製成品|Open exported video|書き出した動画を開く
清除记录|清除記錄|Clear record|履歴を消去
已下载录像暂不可用。|暫時未能開啟已下載錄影。|The downloaded recording is unavailable.|ダウンロード済みの録画を利用できません
第 {0} 条 · 共 {1} 条|第 {0} 項 · 共 {1} 項|{0} of {1}|{0} / {1}
今天|今日|Today|今日
翻译服务|翻譯服務|Translation service|翻訳サービス
当前服务|目前服務|Current provider|現在のサービス
新建配置|新增設定|Add profile|プロファイルを追加
编辑|編輯|Edit|編集
重新读取配置|重新讀取設定|Reload profiles|プロファイルを再読み込み
B 站 Index（内置）|B 站 Index（內置）|Bilibili Index (built-in)|Bilibili Index（組み込み）
（自定义）|（自訂）|(custom)|（カスタム）
{0}（自定义）|{0}（自訂）|{0} (custom)|{0}（カスタム）
所选配置暂不可用|暫時無法使用所選設定|The selected profile is unavailable|選択したプロファイルを利用できません
无法读取自定义配置。|未能讀取自訂設定。|Couldn't load custom profiles.|カスタムプロファイルを読み込めませんでした
正在读取自定义配置…|正在讀取自訂設定…|Loading custom profiles…|カスタムプロファイルを読み込み中…
{0} · 局域网 HTTP 明文传输|{0} · 區域網絡 HTTP 明文傳送|{0} · Unencrypted local HTTP|{0} · ローカル HTTP（暗号化なし）
编辑配置|編輯設定|Edit profile|プロファイルを編集
新建 OpenAI 兼容配置|新增 OpenAI 兼容設定|Add OpenAI-compatible profile|OpenAI 互換プロファイルを追加
配置名称|設定名稱|Profile name|プロファイル名
例如 我的翻译|例如：我的翻譯|Example: My translator|例：マイ翻訳
服务地址|服務網址|Service URL|サービス URL
https://服务地址/v1|https://服務網址/v1|https://service.example/v1|https://service.example/v1
模型 ID|模型 ID|Model ID|モデル ID
服务商提供的模型 ID|服務商提供的模型 ID|Model ID from the provider|サービスが提供するモデル ID
API Key（可选）|API 金鑰（選填）|API key (optional)|API キー（任意）
已保存 · 留空则保留|已儲存 · 留空以保留|Saved · Leave blank to keep|保存済み · 空欄で維持
可留空|可留空|Optional|任意
清除已保存的 API Key|清除已儲存的 API 金鑰|Clear saved API key|保存した API キーを消去
高级请求设置|進階要求設定|Advanced request settings|リクエストの詳細設定
自定义请求头（可选）|自訂要求標頭（選填）|Custom request headers (optional)|カスタムリクエストヘッダー（任意）
例如 X-Api-Key: 值|例如 X-Api-Key: 值|Example: X-Api-Key: value|例：X-Api-Key: value
每行填写一个「名称: 值」。填写新请求头会替换已保存的整组请求头。|每行填寫一組「名稱: 值」。填寫新的要求標頭會取代所有已儲存的標頭。|Enter one “Name: Value” per line. New headers replace the entire saved set.|1 行に「名前: 値」を 1 組入力します。新しいヘッダーを入力すると保存済みの全ヘッダーが置き換わります。
清除已保存的请求头|清除已儲存的要求標頭|Clear saved request headers|保存したヘッダーを消去
API Key 和请求头加密保存在本机。修改请求地址时，请重新填写新地址需要的凭据。局域网 HTTP 会明文传输。|API 金鑰及要求標頭會加密儲存在裝置上。更改網址時，請重新輸入新網址所需的認證資料。區域網絡 HTTP 會以明文傳送。|API keys and headers are stored encrypted on this device. Re-enter the required credentials when changing the URL. Local HTTP sends data unencrypted.|API キーとヘッダーは端末に暗号化して保存します。URL を変更した場合は、新しい URL の認証情報を入力し直してください。ローカル HTTP は平文で送信します。
保存并使用|儲存並使用|Save and use|保存して使用
测试连接|測試連線|Test connection|接続をテスト
正在翻译测试句…|正在翻譯測試句子…|Translating a test sentence…|テスト用の例文を翻訳中…
正在加密保存…|正在加密儲存…|Encrypting and saving…|暗号化して保存中…
已保存并切换翻译服务。|已儲存並切換翻譯服務。|Saved and switched translation providers.|翻訳サービスを保存して切り替えました
连接成功 · {0}|連線成功 · {0}|Connection successful · {0}|接続成功 · {0}
翻译服务暂不可用。|暫時未能使用翻譯服務。|The translation provider is unavailable.|翻訳サービスを利用できません
删除翻译配置「{0}」？|刪除翻譯設定「{0}」？|Delete translation profile “{0}”?|翻訳プロファイル「{0}」を削除しますか？
已删除配置，当前使用内置翻译。|已刪除設定，目前使用內置翻譯服務。|Profile deleted. The built-in service is now active.|プロファイルを削除しました。組み込みサービスに切り替えました
无法启动翻译。|未能開始翻譯。|Couldn't start translation.|翻訳を開始できませんでした
请输入不超过 1200 字的正文。|請輸入不多於 1200 字的內容。|Enter up to 1,200 characters.|本文は 1,200 文字以内で入力してください
当前翻译配置不可用，请检查「翻译服务」设置。|無法使用目前翻譯設定，請檢查「翻譯服務」設定。|The translation profile is unavailable. Check the Translation service settings.|翻訳プロファイルを利用できません。「翻訳サービス」の設定を確認してください
请在 Android 应用中使用翻译服务。|請在 Android 應用程式內使用翻譯服務。|Use the translation service in the Android app.|翻訳サービスは Android アプリで利用してください
翻译服务请求过于频繁，请稍后再试。|翻譯要求太頻密，請稍後再試。|Too many translation requests. Try again in a moment.|翻訳リクエストが多すぎます。しばらくしてからお試しください
翻译任务较多，请稍后再试。|目前翻譯工作較多，請稍後再試。|The translation queue is busy. Try again in a moment.|翻訳処理が混み合っています。しばらくしてからお試しください
翻译服务未返回译文。|翻譯服務沒有傳回譯文。|The translation service returned no text.|翻訳サービスから訳文が返りませんでした
翻译服务已切换，请重新翻译。|已切換翻譯服務，請重新翻譯。|The translation service changed. Translate the text again.|翻訳サービスが切り替わりました。翻訳し直してください
请在 Android 应用中配置翻译服务。|請在 Android 應用程式內設定翻譯服務。|Configure translation in the Android app.|翻訳サービスは Android アプリで設定してください
无法访问翻译配置。|未能存取翻譯設定。|Couldn't access translation profiles.|翻訳プロファイルにアクセスできませんでした
无法读取翻译配置。|未能讀取翻譯設定。|Couldn't read translation profiles.|翻訳プロファイルを読み込めませんでした
需翻译的正文会发送给当前选择的服务。译文保存在本机，也可在弹幕区检索。|要翻譯的內容會傳送至所選服務。譯文會儲存在本機，亦可在彈幕區搜尋。|Text to translate is sent to the selected service. Translations are saved on this device and can be searched in the comments panel.|翻訳する本文は選択したサービスへ送信します。訳文は端末に保存され、コメント欄から検索できます。
自动翻译日语弹幕和醒目留言|自動翻譯日語彈幕及醒目留言|Automatically translate Japanese comments and Super Chats|日本語のコメント・スーパーチャットを自動翻訳
互动信息和译文跟随应用语言|互動資訊及譯文跟隨應用程式語言|Use the app language for interaction details and translations|交流情報と翻訳にアプリの言語を使う
关闭后，互动信息保留原有用语，译文使用简体中文。|關閉後，互動資訊會沿用原有字眼，譯文則使用簡體中文。|When this is off, interaction details use their original wording and translations are in Simplified Chinese.|オフにすると、ギフトなどの表示には元の表記を使い、翻訳先は簡体字中国語になります。
自动翻译弹幕、醒目留言和礼物名称|自動翻譯彈幕、醒目留言及禮物名稱|Automatically translate comments, Super Chats, and gift names|コメント・スーパーチャット・ギフト名を自動翻訳
目标语言已切换，请重新翻译。|已更改目標語言，請重新翻譯。|The target language changed. Translate the text again.|翻訳先の言語が変わりました。もう一度翻訳してください。
B 站 Index 模型|B 站 Index 模型|Bilibili Index model|Bilibili Index モデル
手机上找不到系统文件选择器|裝置上沒有可用的系統檔案選擇器|No system file picker is available|システムのファイル選択画面を利用できません
无法读取选择的字体|未能讀取所選字型|Couldn't read the selected font|選択したフォントを読み込めませんでした
原任务已移除，请重新选择成片|原本的工作已移除，請重新選擇成品|The original job was removed. Choose an export again.|元の処理が削除されました。書き出した動画を選び直してください
这份保存请求已经结束，请重新选择成片|這次儲存要求已結束，請重新選擇成品|This save request has ended. Choose an export again.|保存リクエストは終了しました。書き出した動画を選び直してください
无法列出这个文件夹，请改用逐个选择文件|未能列出這個資料夾的內容，請逐一選擇檔案|Couldn't list this folder. Select the files individually.|フォルダーを表示できませんでした。ファイルを個別に選択してください
已有录像正在另存。|已有錄影正在另存。|A recording is already being saved.|別の録画を保存中です
系统没有可选择文件夹的应用。|系統沒有可選擇資料夾的應用程式。|No system folder picker is available.|フォルダーを選択できるアプリがありません
允许画中画|允許畫中畫|Allow picture-in-picture|ピクチャー イン ピクチャーを許可
系统已关闭本应用的画中画权限。开启后，回到录像再点「小窗播放」。|系統已停用此應用程式的畫中畫權限。啟用後返回錄影，再撳「小視窗播放」。|Picture-in-picture is disabled for this app. Enable it, return to the recording, and tap Picture-in-picture again.|このアプリのピクチャー イン ピクチャーが無効です。許可して録画に戻り、もう一度「ピクチャー イン ピクチャー」をタップしてください
打开系统设置|開啟系統設定|Open system settings|システム設定を開く
没有可打开这项内容的应用|沒有可開啟此內容的應用程式|No app can open this content|この内容を開けるアプリがありません
退出 Bilirec 播放器？|離開 Bilirec 播放器？|Exit Bilirec Player?|Bilirec Player を終了しますか？
退出后，正在播放的录播将会关闭。|離開後會關閉正在播放的錄影。|Exiting will close the current recording.|終了すると、再生中の録画も閉じます
留在这里|留在此頁|Stay|戻る
退出|離開|Exit|終了
这个文件夹里没有可选的 MP4、FLV、弹幕或字幕文件。请选择直接存放录像的子文件夹，或逐个选择文件。|此資料夾內沒有可選擇的 MP4、FLV、彈幕或字幕檔。請選取直接存放錄影的子資料夾，或逐一選擇檔案。|This folder has no MP4, FLV, comment, or subtitle files to open. Choose the subfolder containing the recording or select the files individually.|このフォルダーには MP4・FLV・コメント・字幕ファイルがありません。録画が入ったサブフォルダーを選ぶか、ファイルを個別に選択してください。
选录像，自动勾选同名弹幕和字幕|選擇錄影時會自動剔選同名彈幕及字幕|Choose a recording to automatically select matching comments and subtitles|録画を選ぶと同名のコメント・字幕を自動選択
载入所选文件|載入所選檔案|Load selected files|選択したファイルを読み込む
无法读取文件夹|未能讀取資料夾|Couldn't read the folder|フォルダーを読み込めませんでした
读取已取消|已取消讀取|Reading cancelled|読み込みをキャンセルしました
请先播放一段录像，再选择后台播放方式。|請先播放一段錄影，再選擇背景播放方式。|Play a recording before choosing a background playback mode.|録画を再生してからバックグラウンド再生を選択してください
后台听音读取音轨超时|背景聆聽讀取音軌逾時|Background audio track loading timed out|バックグラウンド音声の読み込みがタイムアウトしました
后台听音预缓冲超时|背景聆聽預先緩衝逾時|Background audio buffering timed out|バックグラウンド音声のバッファリングがタイムアウトしました
后台听音定位进度超时|背景聆聽恢復進度逾時|Restoring background audio position timed out|バックグラウンド音声の再生位置の復元がタイムアウトしました
后台听音起播超时|啟動背景聆聽逾時|Starting background audio timed out|バックグラウンド音声の開始がタイムアウトしました
后台听音连接超时|背景聆聽連線逾時|Background audio connection timed out|バックグラウンド音声に接続できませんでした
无法接续这段录像的音轨。|未能繼續播放此錄影的音軌。|Couldn't resume audio for this recording.|この録画の音声を再開できませんでした
未能接续当前播放进度。|未能恢復目前播放進度。|Couldn't restore the current playback position.|現在の再生位置を復元できませんでした
系统暂时无法返回桌面，已继续播放录像。|系統暫時未能返回主畫面，已繼續播放錄影。|The device couldn't go to the home screen. Video playback has resumed.|ホーム画面に戻れなかったため、録画の再生を再開しました
音频暂时无法开始。|暫時未能播放音訊。|Audio couldn't start.|音声を再生できませんでした
系统暂时无法启动后台听音，已返回视频播放器。|系統暫時未能啟動背景聆聽，已返回影片播放器。|Background audio couldn't start. Returned to video playback.|バックグラウンド音声を開始できず、動画プレーヤーに戻りました
请先打开并播放一段录像，再进入小窗|請先開啟及播放一段錄影，再使用小視窗|Open and play a recording before using picture-in-picture|録画を再生してから小窓を開いてください
这台设备没有系统画中画，可以使用后台听音|此裝置不支援系統畫中畫，可使用背景聆聽|Picture-in-picture isn't supported. Background audio is available.|この端末では小窓を使えません。バックグラウンド音声は利用できます
系统已关闭本应用的画中画，请在画中画设置中打开|系統已關閉此應用程式的畫中畫，請在畫中畫設定啟用|Enable picture-in-picture for this app in system settings|システム設定でこのアプリのピクチャー イン ピクチャーを許可してください
请回到播放器后再打开小窗|請返回播放器再開啟小視窗|Return to the player before opening picture-in-picture|プレーヤーに戻ってから小窓を開いてください
系统暂时无法打开小窗。请检查画中画设置，或使用后台听音|系統暫時未能開啟小視窗。請檢查畫中畫設定，或使用背景聆聽|Couldn't open picture-in-picture. Check its settings or use background audio.|小窓を開けません。設定を確認するか、バックグラウンド音声を利用してください
回放媒体控制|重溫播放控制|Playback controls|再生コントロール
关闭播放|關閉播放|Stop playback|再生を終了
回放已暂停|重溫已暫停|Playback paused|再生を一時停止中
正在缓冲|正在緩衝|Buffering|バッファリング中
回放中|重溫中|Playing|再生中
录播下载|錄播下載|Recording downloads|録画ダウンロード
准备下载录播|準備下載錄影|Preparing recording download|録画のダウンロードを準備中
正在下载录播|正在下載錄影|Downloading recording|録画をダウンロード中
下载录播到本地|將錄影下載至本機|Downloading to this device|端末に録画をダウンロード
另存已下载的录像|另存已下載的錄影|Save copies of downloads|ダウンロードした録画をコピー
正在复制到所选文件夹 · {0}%|正在複製至所選資料夾 · {0}%|Copying to selected folder · {0}%|選択したフォルダーにコピー中 · {0}%
已另存 {0} 个文件：{1}|已另存 {0} 個檔案：{1}|Saved {0} files: {1}|{0} 個のファイルを保存しました：{1}
已取消另存。|已取消另存。|Cancelled saving a copy.|コピーの保存をキャンセルしました
另存失败，请检查目录权限、可用空间或重新选择文件夹。|另存失敗，請檢查資料夾權限及可用空間，或重新選擇資料夾。|Couldn't save a copy. Check folder permissions and free space, or choose another folder.|コピーを保存できませんでした。フォルダーの権限と空き容量を確認するか、別のフォルダーを選んでください
离线视频压制|離線影片壓製|Offline video exports|オフライン動画書き出し
准备恢复压制任务|準備恢復壓製工作|Preparing to resume export|書き出しの再開を準備中
压制完成，可打开应用保存成片|壓製完成，可開啟應用程式儲存成品|Export complete. Open the app to save the video.|書き出しが完了しました。アプリを開いて保存できます
成片已保存到所选文件夹|壓製成品已儲存至所選資料夾|Export saved to the selected folder|選択したフォルダーに書き出した動画を保存しました
压制任务需要处理，点此打开|壓製工作需要處理，撳此開啟|Export needs attention. Tap to open.|書き出しを確認してください。タップで開く
检查录像|檢查錄影|Checking recording|録画を確認中
正在准备 FLV 录像|正在準備 FLV 錄影|Preparing FLV recording|FLV 録画を準備中
正在建立录像压制索引|正在為錄影建立壓製索引|Indexing recording for export|書き出し用の録画インデックスを作成中
读取视频轨道信息|正在讀取影片軌資料|Reading video track information|映像トラックの情報を読み取り中
正在转换兼容音轨|正在轉換成相容的音軌|Converting audio for MP4|MP4 用に音声を変換中
本机无法将源音轨转换为 AAC，压制未输出无声成片|這部裝置無法將原音軌轉成 AAC，已停止輸出，以免成品沒有聲音。|This device could not convert the audio to AAC. Export stopped to avoid creating a silent video.|この端末で音声を AAC に変換できなかったため、無音の動画にならないよう書き出しを中止しました。
无法清理临时音轨|無法清除暫存音軌|Could not remove the temporary audio track.|一時音声トラックを削除できませんでした。
无法读取录像音轨|無法讀取錄影的音軌|Could not read the recording’s audio track.|録画の音声トラックを読み取れませんでした。
暂不支持此 FLV 视频编码（编号 {0}）|暫未支援這個 FLV 影片編碼（編號 {0}）|Unsupported FLV video codec (ID {0}).|この FLV 映像コーデック（ID {0}）には対応していません。
暂不支持 FLV 视频编码 {0}|暫未支援 FLV 影片編碼 {0}|Unsupported FLV video codec {0}.|FLV 映像コーデック {0} には対応していません。
暂不支持此 FLV 音频编码（编号 {0}）|暫未支援這個 FLV 音訊編碼（編號 {0}）|Unsupported FLV audio codec (ID {0}).|この FLV 音声コーデック（ID {0}）には対応していません。
无法识别这段 FLV 的音频编码|無法辨認這段 FLV 的音訊編碼|Could not identify the audio codec in this FLV.|この FLV の音声コーデックを識別できません。
软件解码器无法打开录像视频轨|軟件解碼器無法開啟影片軌|The software decoder could not open the video track.|ソフトウェアデコーダーで映像トラックを開けませんでした。
软件解码器未能读取下一帧|軟件解碼器無法讀取下一格畫面|The software decoder could not read the next frame.|ソフトウェアデコーダーで次のフレームを読み取れませんでした。
录像单帧数据过大|錄影其中一格的資料量過大|A video frame exceeds the supported size.|映像の1フレームが対応サイズを超えています。
软件解码器无法读取这段视频数据|軟件解碼器無法讀取這段影片的資料|The software decoder could not read this video data.|ソフトウェアデコーダーでこの映像データを読み取れませんでした。
无法转换软件解码画面|無法轉換軟件解碼後的畫面|Could not convert a software-decoded frame.|ソフトウェアでデコードした映像を変換できませんでした。
无法将软件解码画面送入合成器|無法將軟件解碼後的畫面送到合成器|Could not send a software-decoded frame to the compositor.|ソフトウェアでデコードした映像を合成処理に渡せませんでした。
压制第 {0} 段，共 {1} 段|正在壓製第 {0} 段，共 {1} 段|Exporting segment {0} of {1}|区間 {0} / {1} を書き出し中
编解码器响应较慢，切换单路重试当前分段|編解碼器回應較慢，切換依次處理後重試目前分段|Codec is responding slowly. Retrying this segment sequentially.|コーデックの応答が遅いため、この区間を直列処理で再試行します
合并成片|合併成品|Merging export|書き出し動画を結合中
成片已就绪|壓製成品已備妥|Export ready|書き出し完了
保存成片|儲存成品|Save exported video|書き出した動画を保存
保存成片 {0}|儲存成品 {0}|Saving exported video {0}|書き出した動画を保存中 {0}
压制已暂停|壓製已暫停|Export paused|書き出しを一時停止しました
无法完成压制|未能完成壓製|Couldn't complete the export|書き出しを完了できませんでした
🎁 礼物|🎁 禮物|🎁 Gift|🎁 ギフト
大航海|大航海|Membership|メンバーシップ
{0} 开通{1} · {2}个月|{0} 開通{1} · {2} 個月|{0} subscribed at the {1} tier · {2} mo.|{0}が{1}に加入 · {2}か月
{0} 送出{1} ×{2}|{0} 送出{1} ×{2}|{0} sent {1} ×{2}|{0}が{1}を贈りました ×{2}
当前录像已切换，请重新添加压制任务|目前錄影已切換，請重新新增壓製工作|The recording changed. Create the export again.|録画が切り替わりました。書き出しを登録し直してください
请重新选择本地录像|請重新選擇本機錄影|Select the local recording again|端末内の録画を選択し直してください
无效的任务标识|工作識別碼無效|Invalid job ID|処理 ID が無効です
无法登记成片保存位置，请返回后重试|未能記錄成品的儲存位置，請返回後重試|Couldn't register the save location. Go back and try again.|保存先を登録できませんでした。戻って再試行してください
此设备没有可用的系统文件选择器|此裝置沒有可用的系統檔案選擇器|No system file picker is available|この端末ではファイル選択画面を使用できません
这项任务没有可打开的成片|此工作沒有可開啟的成品|This job has no exported video to open|この処理には開ける書き出し動画がありません
无法执行压制操作|未能執行壓製操作|Couldn't carry out the export action|書き出し操作を実行できませんでした
无法识别保存类型|無法辨認儲存類型|Unrecognized save type|保存の種類を認識できませんでした
请选择文件夹|請選擇資料夾|Choose a folder|フォルダーを選択してください
这个文件夹不允许创建文件，请选择手机存储或 SD 卡上的可写文件夹|此資料夾不允許新增檔案。請選擇手機儲存空間或 SD 卡上的可寫資料夾|This folder doesn't allow new files. Choose a writable folder on the device or SD card.|このフォルダーではファイルを作成できません。端末や SD カードの書き込み可能なフォルダーを選んでください
无法访问所选文件夹|未能存取所選資料夾|Couldn't access the selected folder|選択したフォルダーにアクセスできませんでした
无法保存文件夹设置|未能儲存資料夾設定|Couldn't save folder settings|フォルダーの設定を保存できませんでした
自选文件夹|自選資料夾|Custom folder|指定したフォルダー
Android/data 保存位置不可用，请在设置中选择其他文件夹|無法使用 Android/data 儲存位置，請在設定選擇其他資料夾|Android/data is unavailable. Choose another folder in Settings.|Android/data を利用できません。設定で別のフォルダーを選択してください
无法在所选目录创建文件，请检查目录权限|未能在所選資料夾新增檔案，請檢查資料夾權限|Couldn't create a file in the selected folder. Check its permissions.|選択したフォルダーにファイルを作成できません。アクセス権限を確認してください
所选目录未能创建文件，请检查权限与存储空间|未能在所選資料夾新增檔案，請檢查權限及儲存空間|Couldn't create a file in the selected folder. Check permissions and available storage.|選択したフォルダーにファイルを作成できません。アクセス権限と空き容量を確認してください
无法打开所选目录中的文件|未能開啟所選資料夾內的檔案|Couldn't open a file in the selected folder|選択したフォルダー内のファイルを開けませんでした
无法访问已保存文件，请在设置中重新授予目录权限|未能存取已儲存檔案，請在設定重新授予資料夾權限|Couldn't access the saved file. Grant folder access again in Settings.|保存済みファイルにアクセスできません。設定でフォルダーへのアクセスを再度許可してください
无法删除原录像文件|未能刪除原有錄影檔案|Couldn't delete the original recording file|元の録画ファイルを削除できませんでした
无法删除所选目录中的文件|未能刪除所選資料夾內的檔案|Couldn't delete a file in the selected folder|選択したフォルダー内のファイルを削除できませんでした
源录像已变更。请清除任务并重新选择原录像|原有錄影已變更，請清除工作並重新選擇原有錄影|The source recording changed. Clear the job and select the recording again.|元の録画が変更されました。書き出し履歴を消去し、録画を選択し直してください
无法读取录像时长|未能讀取錄影時長|Couldn't read the recording duration|録画の再生時間を取得できませんでした
源录像时长已变更，请建立新任务|原有錄影的時長已變更，請建立新工作|The source recording length changed. Start a new export.|元の録画の長さが変更されました。書き出しを新規登録してください
存储空间不足，请清理空间后继续任务|儲存空間不足，請騰出空間後繼續工作|Not enough storage. Free up space and resume the job.|空き容量が不足しています。空き容量を確保してから再開してください
设备存储空间不足，清理空间后可继续|裝置儲存空間不足，騰出空間後可繼續|The device is low on storage. Free up space to resume.|空き容量が不足しています。空き容量を確保すると再開できます
网络连接提前结束。可从已下载位置继续|網絡連線提早中斷，可從已下載位置繼續|The connection ended early. The download can resume where it stopped.|接続が途中で切れました。ダウンロード済みの位置から再開できます
弹幕获取失败|未能取得彈幕|Couldn't fetch comments|コメントを取得できませんでした
字幕获取失败|未能取得字幕|Couldn't fetch subtitles|字幕を取得できませんでした
弹幕未能保存|未能儲存彈幕|Couldn't save comments|コメントを保存できませんでした
字幕未能保存|未能儲存字幕|Couldn't save subtitles|字幕を保存できませんでした
下载已暂停|下載已暫停|Download paused|ダウンロードを一時停止しました
无法下载录像|未能下載錄影|Couldn't download the recording|録画をダウンロードできませんでした
站源已更换，请刷新录像列表|已切換錄播站，請重新整理錄影清單|The server changed. Refresh the recordings list.|サーバーが切り替わりました。録画一覧を更新してください
站源已更换，请重新选择录像|已切換錄播站，請重新選擇錄影|The server changed. Select the recording again.|サーバーが切り替わりました。録画を選び直してください
请重新选择录像|請重新選擇錄影|Select the recording again|録画を選び直してください
配套文件类型无效|配套檔案類型無效|Invalid companion file type|関連ファイルの種類が無効です
未识别的站源操作|無法辨認錄播站操作|Unrecognized server action|サーバー操作を認識できませんでした
下载的录像不可用|無法使用已下載的錄影|Downloaded recording unavailable|ダウンロード済みの録画を利用できません
主播名称或文件夹名太长|主播名稱或資料夾名稱太長|Streamer name or folder path is too long|配信者名またはフォルダー名が長すぎます
登录信息太长|登入資料太長|Login details are too long|ログイン情報が長すぎます
请填写录播站账号|請填寫錄播站帳戶|Enter your server username|サーバーのアカウント名を入力してください
请填写录播站密码|請填寫錄播站密碼|Enter your server password|サーバーのパスワードを入力してください
设备无法安全保存密码。请检查 Android 密钥库后重试|裝置無法安全儲存密碼。請檢查 Android 金鑰庫後重試|Couldn't store the password securely. Check Android Keystore and try again.|パスワードを安全に保存できません。Android Keystore を確認して再試行してください
无法保存站源设置|未能儲存錄播站設定|Couldn't save server settings|サーバー設定を保存できませんでした
站源没有找到「{0}」对应的主播文件夹|錄播站找不到與「{0}」相符的主播資料夾|The server didn't find a streamer folder for “{0}”|サーバーに「{0}」の配信者フォルダーが見つかりませんでした
请先填写录播站地址|請先填寫錄播站網址|Enter the server address first|先にサーバーのアドレスを入力してください
保存的密码无法解密。请重新输入并保存|未能解密已儲存的密碼。請重新輸入並儲存|Couldn't decrypt the saved password. Re-enter and save it.|保存したパスワードを復号できません。入力し直して保存してください
请选择有效的月份|請選擇有效的月份|Select a valid month|有効な月を選択してください
读取录像列表已中止|已停止讀取錄影清單|Loading recordings was cancelled|録画一覧の読み込みをキャンセルしました
当前目录条目太多，请按月份读取|目前資料夾項目過多，請按月份讀取|This folder has too many entries. Load recordings by month.|このフォルダーは件数が多すぎます。月ごとに読み込んでください
此地址未返回 Bilirec 文件列表，请填写后端 API 地址|此網址沒有傳回 Bilirec 檔案清單，請填寫後端 API 網址|This address didn't return a Bilirec file list. Enter the backend API address.|このアドレスから Bilirec のファイル一覧を取得できません。API のアドレスを入力してください
请选择录像|請選擇錄影|Choose a recording|録画を選択してください
站源已更换，请重新选择要下载的录像|已切換錄播站，請重新選擇要下載的錄影|The server changed. Select a recording to download again.|サーバーが切り替わりました。ダウンロードする録画を選び直してください
请先连接录播站|請先連接錄播站|Connect to a recording server first|先に録画サーバーに接続してください
请输入录播站地址|請輸入錄播站網址|Enter the recording server address|録画サーバーのアドレスを入力してください
请输入有效的 https:// 站源地址|請輸入有效的 https:// 錄播站網址|Enter a valid https:// server address|有効な https:// サーバーアドレスを入力してください
站源只需后端地址，去掉问号和井号后面的内容|只需輸入錄播站後端網址，請移除問號或井號及其後的內容|Enter only the backend address. Remove any query or fragment.|API のアドレスだけを入力してください。クエリやフラグメントは削除してください
公网录播站请使用 HTTPS。HTTP 仅用于明确指定的局域网地址|公開錄播站請使用 HTTPS。HTTP 只適用於明確指定的區域網絡網址|Public servers require HTTPS. HTTP is supported for explicit local-network addresses.|公開サーバーには HTTPS が必要です。HTTP はローカルネットワークのアドレスに限り使用できます
录播文件路径无效|錄播檔案路徑無效|Invalid recording file path|録画ファイルのパスが無効です
站源返回了网页或无效数据，请填写 Bilirec 后端 API 地址|錄播站傳回網頁或無效資料，請填寫 Bilirec 後端 API 網址|The server returned a web page or invalid data. Enter the Bilirec backend API address.|サーバーから Web ページまたは無効なデータが返されました。Bilirec API のアドレスを入力してください
站源需要登录，或账号密码已经失效|錄播站需要登入，或帳戶密碼已失效|The server requires login, or the credentials have expired.|ログインが必要か、認証情報の有効期限が切れています
该账号没有读取此录播的权限|此帳戶沒有讀取這段錄影的權限|This account can't access the recording|このアカウントには録画へのアクセス権がありません
此站找不到指定目录或录像|錄播站找不到指定的資料夾或錄影|Server couldn't find the specified folder or recording|指定のフォルダーまたは録画が見つかりません
站源要求重定向，请填写跳转后的正式 API 地址|錄播站要求重新導向，請填寫重新導向後的 API 網址|The server redirects this address. Enter the final API URL.|サーバーがリダイレクトします。転送先の API アドレスを入力してください
录播站暂时繁忙（HTTP {0}）|錄播站暫時繁忙（HTTP {0}）|The server is temporarily busy (HTTP {0})|録画サーバーが混み合っています（HTTP {0}）
录播站返回 HTTP {0}|錄播站傳回 HTTP {0}|Server returned HTTP {0}|録画サーバーから HTTP {0} が返されました
连接录播站超时|連接錄播站逾時|Connection to the server timed out|録画サーバーへの接続がタイムアウトしました
无法建立录播站的 HTTPS 连接，请检查端口和证书|無法以 HTTPS 連接錄播站，請檢查連接埠及憑證。|Could not connect to the recording server over HTTPS. Check the port and certificate.|録画サーバーに HTTPS で接続できません。ポートと証明書を確認してください。
无法解析录播站地址，请检查网络或 DNS|未能解析錄播站網址，請檢查網絡或 DNS|Couldn't resolve the server address. Check your network or DNS.|サーバーの名前を解決できません。ネットワークまたは DNS を確認してください
无法连接录播站，请检查地址和网络|未能連接錄播站，請檢查網址及網絡|Couldn't connect. Check the server address and your network.|接続できませんでした。サーバーのアドレスとネットワークを確認してください
录播站响应无法处理，请检查站源设置|無法處理錄播站的回應，請檢查錄播站設定|Couldn't process the server response. Check your server settings.|サーバーの応答を処理できませんでした。サーバー設定を確認してください
录播站拒绝了账号或密码|錄播站拒絕接受帳戶或密碼|The server rejected the username or password|サーバーがアカウント名またはパスワードを拒否しました
登录响应没有提供 Bilirec 会话|登入回應沒有提供 Bilirec 工作階段|Login returned no Bilirec session|ログイン応答に Bilirec セッションがありません
此地址是网页入口，请填写 Bilirec 后端 API 地址|此網址為網頁入口，請填寫 Bilirec 後端 API 網址|This address opens a website. Enter the Bilirec backend API address.|このアドレスは Web サイト用です。Bilirec API のアドレスを入力してください
无法读取公开录播站的访客连接设置|未能讀取公開錄播站的訪客連線設定|Couldn't load the public server's guest connection settings|公開サーバーのゲスト接続設定を読み込めませんでした
公开录播站的连接设置过大|公開錄播站的連線設定過大|The public server's connection settings are too large|公開サーバーの接続設定が大きすぎます
翻译配置内容过长。|翻譯設定內容太長。|Translation profile is too long.|翻訳プロファイルが長すぎます
无法识别翻译设置操作。|無法辨認翻譯設定操作。|Unrecognized translation settings action.|翻訳設定の操作を認識できませんでした
无法读取或保存本机加密翻译配置。|未能讀取或儲存本機的加密翻譯設定。|Couldn't read or save encrypted translation profiles.|暗号化された翻訳プロファイルを読み込み、または保存できませんでした
无法处理翻译配置。|未能處理翻譯設定。|Couldn't process the translation profile.|翻訳プロファイルを処理できませんでした
请选择可用的翻译模型。|請選擇可使用的翻譯模型。|Choose an available translation model.|利用できる翻訳モデルを選択してください
翻译已结束。|翻譯已結束。|Translation ended.|翻訳処理は終了しました
服务返回了不同的模型，请重试或重新选择模型。|服務傳回了其他模型，請重試或重新選擇模型。|The service returned a different model. Retry or choose another model.|サービスから別のモデルが返されました。再試行するかモデルを選び直してください
译文超出长度限制，请缩短正文后重试。|譯文超出長度限制，請縮短內容後重試。|The translation is over the length limit. Shorten the source text and retry.|訳文が長さの上限を超えました。本文を短くして再試行してください
翻译服务没有返回可用译文。|翻譯服務沒有傳回可用的譯文。|The translation service returned no usable translation.|翻訳サービスから使用できる訳文が返りませんでした
连接翻译服务超时，请检查网络后重试。|連接翻譯服務逾時，請檢查網絡後重試。|Connection to the translation service timed out. Check your network and retry.|翻訳サービスへの接続がタイムアウトしました。ネットワークを確認して再試行してください
无法读取翻译服务返回的译文。|未能讀取翻譯服務傳回的譯文。|Couldn't read the text returned by the translation service.|翻訳サービスからの訳文を読み込めませんでした
暂时无法连接翻译服务，请检查网络和服务地址。|暫時未能連接翻譯服務，請檢查網絡及服務網址。|Couldn't connect to the translation service. Check the network and service URL.|翻訳サービスに接続できません。ネットワークとサービス URL を確認してください
翻译地址或模型不可用（HTTP 404）。|無法使用翻譯網址或模型（HTTP 404）。|Translation URL or model unavailable (HTTP 404).|翻訳 URL またはモデルを利用できません（HTTP 404）
B 站 Index 拒绝了访问，请稍后重试。|B 站 Index 拒絕存取，請稍後重試。|Bilibili Index denied access. Try again later.|Bilibili Index へのアクセスが拒否されました。しばらくしてから再試行してください
鉴权失败，请检查 API Key 和请求头。|驗證失敗，請檢查 API 金鑰及要求標頭。|Authentication failed. Check the API key and request headers.|認証に失敗しました。API キーとリクエストヘッダーを確認してください
翻译服务返回了重定向，请填写最终地址。|翻譯服務要求重新導向，請填寫最終網址。|The translation service returned a redirect. Enter the final URL.|翻訳サービスからリダイレクトが返りました。転送先の URL を入力してください
翻译服务暂时不可用，请稍后再试。|暫時未能使用翻譯服務，請稍後再試。|Translation service unavailable. Try again later.|翻訳サービスを利用できません。しばらくしてからお試しください
服务未接受本次翻译（HTTP {0}）。|服務未接受這次翻譯要求（HTTP {0}）。|The service rejected the translation request (HTTP {0}).|翻訳リクエストが拒否されました（HTTP {0}）
请填写有效的翻译服务地址。|請填寫有效的翻譯服務網址。|Enter a valid translation service URL.|有効な翻訳サービス URL を入力してください
翻译服务地址格式不正确。|翻譯服務網址格式不正確。|Invalid translation service URL format.|翻訳サービス URL の形式が正しくありません
地址需包含主机名，且不能含账号、查询参数或锚点。|網址須包含主機名稱，並且不可包含帳戶、查詢參數或錨點。|The URL must include a hostname and exclude credentials, query strings, and fragments.|URL にはホスト名が必要です。認証情報、クエリ、フラグメントは含められません
公网翻译服务需使用 HTTPS。HTTP 支持本机和数字局域网地址。|公開翻譯服務須使用 HTTPS。HTTP 支援本機及使用 IP 的區域網絡網址。|Public translation services require HTTPS. HTTP supports localhost and numeric local-network addresses.|公開翻訳サービスには HTTPS が必要です。HTTP は localhost とローカルネットワークの IP アドレスに対応します
请填写服务的最终请求路径。|請填寫服務的最終要求路徑。|Enter the final request path for the service.|サービスの最終的なリクエストパスを入力してください
自定义请求头请按「名称: 值」填写。|自訂要求標頭請按「名稱: 值」填寫。|Enter custom headers as “Name: Value”.|カスタムヘッダーは「名前: 値」で入力してください
已有同名翻译配置。|已有同名翻譯設定。|A translation profile already has this name.|同じ名前の翻訳プロファイルがすでにあります
最多可保存 32 条自定义配置。|最多可儲存 32 個自訂設定。|You can save up to 32 custom profiles.|カスタムプロファイルは 32 件まで保存できます
弹幕暂不可用|暫時未能載入彈幕|Comments are unavailable|コメントを読み込めません
字幕暂不可用|暫時未能載入字幕|Subtitles are unavailable|字幕を読み込めません
视频已保存，{0}。点「继续下载」补齐附件|影片已儲存，{0}。撳「繼續下載」補下載相關檔案。|Video saved. {0}. Tap Resume download to get the missing files.|動画を保存しました。{0}。「ダウンロードを再開」をタップして不足分を取得してください。
无法识别的下载操作|無法識別這項下載操作|Unknown download action|ダウンロード操作を認識できません
请先连接站源并选择一段 MP4 或 FLV 录像|請先連接錄播站，再選擇一段 MP4 或 FLV 錄影|Connect to a recording server and select an MP4 or FLV recording first.|先に録画サーバーに接続し、MP4 または FLV の録画を選んでください
这段录像仍在录制，结束后可下载|這段錄影仍在錄製，結束後即可下載|This recording is still in progress. You can download it when it ends.|この録画は収録中です。終了後にダウンロードできます
无法创建录像下载目录|未能建立錄影下載資料夾|Couldn't create the recording download folder|録画のダウンロードフォルダーを作成できませんでした
请返回应用，并在已下载录像中继续下载|請返回應用程式，在「已下載錄影」繼續下載|Return to Downloaded recordings in the app to resume.|アプリの「ダウンロード済みの録画」に戻って再開してください
正在另存这段录像，请先完成或取消另存。|正在另存這段錄影，請待另存完成或先取消另存。|This recording is being copied. Wait for the copy to finish or cancel it.|この録画を別の場所に保存中です。完了を待つか、保存を中止してください
只能取消尚未完成的下载。请刷新下载状态|只可取消未完成的下載，請重新整理下載狀態|Only unfinished downloads can be cancelled. Refresh the download status.|未完了のダウンロードのみ中止できます。状態を更新してください
压制任务仍需要这段录像。请先完成或清除压制任务|壓製工作仍需使用這段錄影。請先完成或清除壓製工作|An encoding job still needs this recording. Finish or remove the job first.|エンコードにこの録画を使用しています。先に処理を完了するか、削除してください
请先暂停下载，再移除录像|請先暫停下載，再移除錄影|Pause the download before removing the recording.|録画を削除する前にダウンロードを一時停止してください
无法移除录像文件|未能移除錄影檔案|Couldn't remove the recording file|録画ファイルを削除できませんでした
无法移除下载记录|未能移除下載記錄|Couldn't remove the download entry|ダウンロード履歴を削除できませんでした
无法移除录像目录|未能移除錄影資料夾|Couldn't remove the recording folder|録画フォルダーを削除できませんでした
已保存的录像不可用，请检查目录权限，或点继续下载|無法開啟已儲存的錄影。請檢查資料夾權限，或撳「繼續下載」|Can't access the saved recording. Check folder permissions or tap Resume download.|保存した録画を開けません。フォルダーの権限を確認するか、ダウンロードを再開してください
录像尚未下载完成|錄影仍未下載完成|The recording hasn't finished downloading.|録画のダウンロードが完了していません
无法读取本地弹幕|未能讀取本機彈幕|Couldn't read the downloaded comments|端末のコメントを読み込めませんでした
无法读取本地字幕|未能讀取本機字幕|Couldn't read the downloaded subtitles|端末の字幕を読み込めませんでした
无效的录像编号|錄影編號無效|Invalid recording ID|録画 ID が無効です
下载任务不存在|找不到這項下載工作|Download not found|ダウンロードが見つかりません
互动文件超过本地导入上限|互動檔案太大，無法匯入本機|The interaction file exceeds the local import limit.|コメント・ギフト履歴のファイルが端末の読み込み上限を超えています
下载暂时无法完成。请检查网络和存储空间后重试|下載暫時未能完成。請檢查網絡及儲存空間後再試|Couldn't finish downloading. Check your connection and free space, then retry.|ダウンロードを完了できません。通信状態と空き容量を確認して再試行してください
已有文件正在另存，请等待完成。|正在另存其他檔案，請稍候。|Another file is being copied. Wait for it to finish.|ほかのファイルを保存中です。完了までお待ちください
录像尚未完整下载。|錄影仍未下載完成。|The recording hasn't finished downloading.|録画のダウンロードが完了していません
无法记录另存任务。|未能登記另存工作。|Couldn't register the copy operation.|コピーの処理を登録できませんでした
请返回应用后重新另存。|請返回應用程式，再試一次另存。|Return to the app and try saving a copy again.|アプリに戻って、別の場所への保存をやり直してください
上次另存中断，目标目录中的临时文件未能清理。|上次另存中斷，未能清除目標資料夾內的暫存檔案。|The last copy was interrupted. Temporary files remain in the destination folder.|前回のコピーが中断され、保存先に一時ファイルが残っています
已下载的原片不可用。|無法開啟已下載的原片。|Can't access the downloaded original.|ダウンロードした元の動画を開けません
无法检查目标文件夹中已有的文件。|未能檢查目標資料夾內的現有檔案。|Couldn't check the files already in the destination folder.|保存先にあるファイルを確認できませんでした
目标文件夹未能创建新文件，已停止另存。|未能在目標資料夾建立新檔案，已停止另存。|Stopped copying because a new file couldn't be created in the destination folder.|保存先に新規ファイルを作成できないため、コピーを停止しました
无法记录新建文件。|未能登記新建的檔案。|Couldn't record which file was created.|作成したファイルの情報を記録できませんでした
目标文件夹更改了文件名，请选择支持该名称的文件夹后重试。|目標資料夾更改了檔名。請選擇支援原檔名的資料夾再試。|The destination changed the filename. Try a folder that supports the original name.|保存先でファイル名が変更されました。元の名前を使えるフォルダーを選び直してください
目标目录无法写入。|無法寫入目標資料夾。|Can't write to the destination folder.|保存先のフォルダーに書き込めません
复制未完成，请检查目标剩余空间。|複製未完成，請檢查目標位置的可用空間。|The copy was incomplete. Check free space at the destination.|コピーが完了していません。保存先の空き容量を確認してください
部分本次创建的文件无法清理，请查看所选目录。|有部分今次建立的檔案未能清除，請查看所選資料夾。|Some files from this copy couldn't be removed. Check the selected folder.|今回作成したファイルの一部を削除できませんでした。保存先を確認してください
无法完成录像文件的落盘|未能完成儲存錄影檔案|Couldn't finish saving the recording file|録画ファイルを最後まで保存できませんでした
录播站未提供分段校验信息，无法继续同一录像|錄播站未有提供分段驗證資料，無法續傳這段錄影|The server didn't provide a validator for resuming this recording.|録画サーバーから検証情報を取得できず、この録画のダウンロードを再開できません
录播下载失败（HTTP {0}）|錄影下載失敗（HTTP {0}）|Recording download failed (HTTP {0})|録画のダウンロードに失敗しました（HTTP {0}）
站点未返回 MP4 视频文件|錄播站未有傳回 MP4 影片檔案|The server didn't return an MP4 video.|サーバーから MP4 動画を取得できませんでした
录播站返回了无法校验的压缩传输|錄播站傳回的壓縮資料無法核對|The server sent compressed data that couldn't be verified.|サーバーから届いた圧縮データを検証できませんでした
站点返回的录像断点不匹配|錄播站傳回的錄影續傳位置不符|The server returned a different resume position.|サーバーの応答がダウンロードの再開位置と一致しません
在线录像已变更，请移除未完成的任务后重新下载|網上錄影已變更，請移除未完成的工作再重新下載|The online recording changed. Remove the unfinished job and download it again.|サーバー上の録画が変更されました。未完了のダウンロードを削除して、もう一度取得してください
录像响应字节数超过站点声明的长度|收到的錄影資料超出錄播站標示的大小|The recording exceeds the size reported by the server.|受信した録画データがサーバーの提示したサイズを超えました
下载文件缺少有效的 FLV 视频头|下載的檔案沒有有效的 FLV 影片標頭|The downloaded file has an invalid FLV header.|ダウンロードしたファイルの FLV ヘッダーが無効です
FLV 里没有完整的视频数据，请等该段录制完成后再下载|FLV 未有完整影片資料，請待這段錄影結束後再下載|This FLV doesn't yet contain complete video data. Download it after the recording ends.|FLV の動画データが不完全です。録画終了後にダウンロードしてください
下载文件缺少可用的视频轨道|下載的檔案沒有可用的影片軌|The downloaded file has no usable video track.|ダウンロードしたファイルに再生可能な映像トラックがありません
下载的文件未通过 MP4 校验|下載的檔案未能通過 MP4 驗證|The downloaded file failed MP4 validation.|ダウンロードしたファイルを正しい MP4 として確認できませんでした
播放通道已关闭|播放連線已關閉|The playback connection is closed.|再生用の接続は閉じられました
无法识别站源|無法識別錄播站|Couldn't identify the recording server|録画サーバーを識別できませんでした
请重新输入站源密码|請重新輸入錄播站密碼|Re-enter the recording server password.|録画サーバーのパスワードを入力し直してください
请选择可回放的 MP4|請選擇可播放的 MP4|Choose a playable MP4 file.|再生できる MP4 を選んでください
站源提供的录像地址缺少安全连接|錄播站提供的錄影網址未使用安全連線|The server supplied an insecure recording URL.|サーバーが提示した録画 URL は安全な接続を使用していません
站源返回了不完整的录像跳转地址|錄播站傳回的錄影重新導向網址不完整|The server returned an incomplete redirect URL for the recording.|録画の転送先 URL が不完全です
录像跳转地址缺少安全连接|錄影的重新導向網址未使用安全連線|The recording's redirect URL uses an insecure connection.|録画の転送先 URL は安全な接続を使用していません
录播站的录像地址跳转次数过多|錄播站的錄影網址重新導向次數太多|Too many redirects for this recording.|録画 URL のリダイレクト回数が多すぎます
这个文件链接返回的内容不是视频|此檔案連結傳回的內容並非影片|This file link didn't return a video.|このリンクから動画を取得できませんでした
该条目没有有效的 FLV 视频文件头|這個項目沒有有效的 FLV 影片標頭|This entry has an invalid FLV header.|この項目の FLV ヘッダーは無効です
该条目没有有效的 MP4 文件头|這個項目沒有有效的 MP4 檔案標頭|This entry has an invalid MP4 header.|この項目の MP4 ヘッダーは無効です
文件太大，无法在手机上一次读取|檔案太大，手機無法一次過讀取|The file is too large to read at once on this device.|ファイルが大きすぎるため、この端末では一度に読み込めません
输出 {0} FPS|輸出 {0} FPS|Output {0} FPS|出力 {0} FPS
目标 {0} Mbps|目標 {0} Mbps|Target {0} Mbps|目標 {0} Mbps
原录像约 {0} FPS|原片約 {0} FPS|Source about {0} FPS|元の録画は約 {0} FPS
所选上限 {0} FPS|設定上限 {0} FPS|Selected limit {0} FPS|設定上限 {0} FPS
保留原帧率|保留原有幀率|Keep source frame rate|元のフレームレートを維持
当前编码路径已降低帧率|目前的編碼方式已調低幀率|Frame rate reduced by the current encoder configuration|現在のエンコード設定でフレームレートを下げています
{0}× 实时 · 剩余约 {1} 秒|{0} 倍即時速度 · 尚餘約 {1} 秒|{0}× real time · About {1} s left|リアルタイムの {0} 倍 · 残り約 {1} 秒
已保存到录像的第 {0} 秒|已儲存至錄影的第 {0} 秒|Saved through {0} s of the recording|録画の {0} 秒まで保存済み
{0} 点击播放可返回视频。|{0} 撳播放即可返回影片。|{0} Tap Play to return to the video.|{0} 再生をタップすると動画に戻ります。
这段录像的音轨暂时无法播放（{0} / {1}）。|暫時無法播放這段錄影的音軌（{0} / {1}）。|Can't play this audio track right now ({0} / {1}).|現在この音声トラックを再生できません（{0} / {1}）。
无法读取这段录像的后台音频，请重新打开录像。|無法讀取這段錄影的背景音訊，請重新開啟錄影。|Can't read the audio for background playback. Reopen the recording.|バックグラウンド再生用の音声を読み込めません。録画を開き直してください。
纯音频读取中断，已退出后台听音。|音訊讀取中斷，已結束背景播放。|The audio stream was interrupted. Background playback has stopped.|音声の読み込みが途切れたため、バックグラウンド再生を終了しました。
暂时无法单独读取这段录像的音轨。|暫時無法單獨讀取這段錄影的音軌。|Can't load a separate audio stream for this recording right now.|現在、この録画の音声だけを読み込むことができません。
无法打开录像音轨，请检查文件访问权限。|無法開啟錄影音軌，請檢查檔案存取權限。|Can't open the audio track. Check file access permissions.|音声トラックを開けません。ファイルへのアクセス権を確認してください。
这段录像没有音轨，可返回画面继续观看。|這段錄影沒有音軌，可以返回影片繼續觀看。|This recording has no audio track. Return to the video to keep watching.|この録画には音声トラックがありません。映像に戻ると視聴を続けられます。
无法读取录像的音轨。|無法讀取錄影的音軌。|Can't read the recording's audio track.|録画の音声トラックを読み込めません。
无法定位到当前的回放进度。|無法跳至目前的播放位置。|Can't seek to the current playback position.|現在の再生位置に移動できません。
音频缓冲超时，已退出后台听音。|音訊緩衝逾時，已結束背景播放。|Audio buffering timed out. Background playback has stopped.|音声のバッファリングがタイムアウトし、バックグラウンド再生を終了しました。
设备未能开启这段录像的音频输出。|裝置無法播放這段錄影的音訊。|This device couldn't start audio output for the recording.|この録画の音声出力を開始できませんでした。
音频输出已中断，请重新打开录像。|音訊輸出已中斷，請重新開啟錄影。|Audio output stopped. Reopen the recording.|音声出力が途切れました。録画を開き直してください。
音频缓冲已中断，请重新打开录像。|音訊緩衝已中斷，請重新開啟錄影。|Audio buffering stopped. Reopen the recording.|音声のバッファリングが中断しました。録画を開き直してください。
自定义字体|自訂字型|Custom font|カスタムフォント
请选择有效的单字体 TTF 或 OTF 文件|請選擇有效的單一字型 TTF 或 OTF 檔案|Choose a valid TTF or OTF file containing a single font.|単一のフォントを含む有効な TTF または OTF ファイルを選んでください。
无法创建字体目录|無法建立字型資料夾|Couldn't create the fonts folder.|フォント用フォルダーを作成できませんでした。
无法打开选择的字体文件|無法開啟所選字型檔案|Couldn't open the selected font file.|選択したフォントファイルを開けませんでした。
导入已中断|匯入已中斷|Import interrupted|読み込みが中断されました
无法保存字体文件|無法儲存字型檔案|Couldn't save the font file.|フォントファイルを保存できませんでした。
所选目录无法提供可定位文件，请选择手机存储或 SD 卡上的文件夹|所選資料夾無法以指定位置讀寫檔案，請選擇手機儲存空間或 SD 卡上的資料夾。|This folder doesn't support seeking within files. Choose a folder in internal storage or on an SD card.|選択したフォルダーではファイル内の移動ができません。内部ストレージか SD カードのフォルダーを選んでください。
所选目录不支持随机定位，请选择手机存储或 SD 卡上的文件夹|所選資料夾不支援隨機存取，請選擇手機儲存空間或 SD 卡上的資料夾。|This folder doesn't support random access. Choose a folder in internal storage or on an SD card.|選択したフォルダーはランダムアクセスに対応していません。内部ストレージか SD カードのフォルダーを選んでください。
所选目录不支持断点写入，请选择手机存储或 SD 卡上的文件夹|所選資料夾不支援接續寫入，請選擇手機儲存空間或 SD 卡上的資料夾。|This folder doesn't support resuming writes. Choose a folder in internal storage or on an SD card.|選択したフォルダーでは書き込みを再開できません。内部ストレージか SD カードのフォルダーを選んでください。
请选择支持的译文语言。|請選擇支援的譯文語言。|Choose a supported translation language.|対応している翻訳先の言語を選んでください
请先使用系统文件选择器打开手机上的录像|請先用系統檔案選擇器開啟手機上的錄影|Open a recording on your phone using the system file picker first.|先にシステムのファイル選択画面で端末内の録画を開いてください。
无法读取压制参数|無法讀取壓製設定|Couldn't read the export settings.|書き出し設定を読み込めませんでした。
本机内存不足以导入这份互动数据。可减少压制叠层后重试|裝置記憶體不足，無法匯入這份互動資料。請減少壓製時疊加的內容再試。|Not enough memory to import the interactions. Try exporting with fewer overlays.|メモリが不足してコメントなどのデータを読み込めません。重ねる項目を減らして再度お試しください。
无法建立压制工作目录|無法建立壓製暫存資料夾|Couldn't create the export working folder.|書き出し用の作業フォルダーを作成できませんでした。
无法读取已保存的压制任务|無法讀取已儲存的壓製工作|Couldn't read the saved export job.|保存された書き出しジョブを読み込めませんでした。
无法读取压制任务列表|無法讀取壓製工作清單|Couldn't load the export jobs list.|書き出しジョブの一覧を読み込めませんでした。
请先暂停这项任务，稍后再删除|請先暫停這項工作，再將它刪除|Pause this job before deleting it.|ジョブを一時停止してから削除してください。
无法清理未完成的压制文件|無法清理未完成的壓製檔案|Couldn't remove the unfinished export file.|未完了の書き出しファイルを削除できませんでした。
请通过文件选择器指定保存位置|請用檔案選擇器指定儲存位置|Select a save location in the file picker.|ファイル選択画面で保存先を指定してください。
请选择一个文件夹作为保存位置|請選擇儲存資料夾|Select a folder to save to.|保存先のフォルダーを選んでください。
没有可保存的成片|沒有可儲存的成品|No exported video to save.|保存できる書き出し済み動画がありません。
这项任务正在处理，请稍候|正在處理這項工作，請稍候|This job is still being processed. Please wait.|このジョブは処理中です。しばらくお待ちください。
无效任务标识|工作識別碼無效|Invalid job ID|ジョブ ID が無効です
请在列表中选择具体的压制任务|請在清單選擇要處理的壓製工作|Select an export job from the list.|一覧から書き出しジョブを選んでください。
压制任务目录与记录不一致|壓製工作資料夾與記錄不符|The export folder doesn't match the job record.|書き出し用フォルダーとジョブの記録が一致しません。
任务标识错误|工作識別碼有誤|Incorrect job ID|ジョブ ID が正しくありません
无法读取压制记录|無法讀取壓製記錄|Couldn't read the export history.|書き出し履歴を読み込めませんでした。
系统未能保留文件访问权限，请从本地文件目录重新选择|系統未能保留檔案存取權限，請在本機資料夾重新選擇檔案。|File access permission expired. Select the file again from local storage.|ファイルのアクセス権を保持できませんでした。端末内のフォルダーから選び直してください。
Android 暂时无法启动后台压制，请在应用打开时点继续|Android 暫時無法啟動背景壓製，請開啟應用程式後撳「繼續」。|Android couldn't start background encoding. Open the app and tap Resume.|バックグラウンドでの書き出しを開始できません。アプリを開いて「再開」をタップしてください。
设备可用内存不足。可降低输出清晰度或减少压制叠层后重试|裝置記憶體不足。請調低輸出解像度或減少疊加內容再試。|Not enough memory. Lower the output resolution or use fewer overlays and try again.|メモリが不足しています。出力解像度を下げるか、重ねる項目を減らして再度お試しください。
压制期间源录像发生变更，请清除任务并重新选择原录像|原片在壓製期間有變，請清除工作並重新選擇原片。|The source changed during export. Clear the job and reselect the original recording.|書き出し中に元の録画が変更されました。ジョブを削除して録画を選び直してください。
成片写入不完整，请检查可用空间|成品未完整寫入，請檢查剩餘空間。|The export was only partially written. Check available storage.|動画を最後まで書き込めませんでした。空き容量を確認してください。
源文件无法读取|無法讀取原檔|Can't read the source file.|元のファイルを読み込めません。
压制输出为空或不完整|壓製成品為空或不完整|The exported file is empty or incomplete.|書き出したファイルが空か、不完全です。
视频缺少可解码的起始关键帧|影片開首缺少可解碼的關鍵幀|The video has no decodable initial keyframe.|動画の先頭にデコード可能なキーフレームがありません。
压制输出没有视频轨道|壓製成品沒有影像軌|The export has no video track.|書き出したファイルに映像トラックがありません。
无法整理上次中断的临时文件|無法清理上次中斷後留下的暫存檔|Couldn't clean up temporary files from the previous attempt.|前回中断した処理の一時ファイルを整理できませんでした。
无法提交压制文件|無法寫入最終壓製檔案|Couldn't finalize the export file.|書き出しファイルを確定できませんでした。
找不到完整的压制文件|找不到完整的壓製檔案|Couldn't find a complete export file.|完成した書き出しファイルが見つかりません。
请重新选择成片保存位置|請重新選擇成品儲存位置|Select the export location again.|動画の保存先を選び直してください。
保存文件的大小校验失败|儲存後的檔案大小與原檔不符|The saved file size doesn't match the expected size.|保存したファイルのサイズが一致しません。
无法完成下载目录发布|無法將成品存入下載資料夾|Couldn't publish the export to Downloads.|ダウンロードフォルダーへの保存を完了できませんでした。
该文件夹无法新建成片，请选择手机内部存储中的可写文件夹|無法在這個資料夾建立成品，請改選手機內可寫入的資料夾。|Can't create an export in this folder. Choose a writable folder in internal storage.|このフォルダーには動画を作成できません。内部ストレージの書き込み可能なフォルダーを選んでください。
无法在所选文件夹建立临时文件|無法在所選資料夾建立暫存檔|Couldn't create a temporary file in the selected folder.|選択したフォルダーに一時ファイルを作成できませんでした。
该文件夹不支持安全重命名。成片已保留，请换一个本地文件夹|這個資料夾不支援安全重新命名。成品已保留，請改選其他本機資料夾。|This folder can't safely rename files. Your export is available. Choose another local folder.|このフォルダーでは安全に名前を変更できません。動画は保持されています。別の端末内フォルダーを選んでください。
所选文件夹已有同名文件，请更换保存位置|所選資料夾已有同名檔案，請改選其他儲存位置。|A file with that name already exists. Choose another save location.|同名のファイルがすでにあります。別の保存先を選んでください。
无法完成成片重命名。成片已保留，可重试或更换文件夹|無法重新命名成品。成品已保留，可以重試或改選資料夾。|Couldn't rename the exported video. It's still available. Try again or choose another folder.|動画の名前を変更できませんでした。動画は保持されています。再試行するか、別のフォルダーを選んでください。
无法读取保存文件夹|無法讀取儲存資料夾|Couldn't read the save folder.|保存先のフォルダーを読み込めませんでした。
无法核对子文件权限|無法核對資料夾內的檔案權限|Couldn't verify file permissions in the folder.|フォルダー内のファイルの権限を確認できませんでした。
无法重新读取保存的文件|無法重新讀取已儲存的檔案|Couldn't reopen the saved file.|保存したファイルを開き直せませんでした。
无法在下载目录建立成片|無法在下載資料夾建立成品|Couldn't create the exported video in Downloads.|ダウンロードフォルダーに動画を作成できませんでした。
无法打开保存位置|無法開啟儲存位置|Couldn't open the save location.|保存先を開けませんでした。
未能完整复制成片|未能完整複製成品|Couldn't copy the complete exported video.|書き出した動画を最後までコピーできませんでした。
录制文件里没有视频轨|錄影檔案沒有影像軌|No video track in the recording.|録画に映像トラックがありません。
无法确定这段录像的大小或时长|無法判斷這段錄影的尺寸或片長|Couldn't determine the recording dimensions or duration.|録画のサイズまたは長さを判定できません。
无法读取 MP4 样本表|無法讀取 MP4 樣本表|Couldn't read the MP4 sample table.|MP4 のサンプルテーブルを読み込めません。
编码器无法沿用已完成分段的尺寸和帧率|編碼器無法沿用已完成分段的尺寸及幀率|The encoder can't match the dimensions and frame rate of completed segments.|完了した区間と同じサイズとフレームレートを設定できません。
无法确认原视频的帧率|無法確認原片的幀率|Couldn't determine the source frame rate.|元のフレームレートを確認できません。
此编码器无法保留原分辨率和帧率|這個編碼器無法保留原片的解像度及幀率|This encoder can't preserve the source resolution and frame rate.|このエンコーダーでは元の解像度とフレームレートを維持できません。
本机的 AVC 编码器不支持这段录像的尺寸|本機的 AVC 編碼器不支援這段錄影的尺寸|This device's AVC encoder doesn't support these video dimensions.|この端末の AVC エンコーダーはこの映像サイズに対応していません。
编码器不支持任务选定的 AVC 配置|編碼器不支援這項工作所選的 AVC 設定|The encoder doesn't support the selected AVC configuration.|選択した AVC 設定はこのエンコーダーで使用できません。
这台设备没有支持离线合成的 AVC 编码器|這部裝置沒有支援離線合成的 AVC 編碼器|No AVC encoder supports offline compositing on this device.|この端末にはオフライン合成に対応する AVC エンコーダーがありません。
原压制任务的解码器暂时不可用，请重试此任务|原有工作的解碼器暫時無法使用，請重試。|The decoder used for this job is unavailable. Retry the job.|このジョブで使用していたデコーダーを利用できません。再試行してください。
本机没有能够打开该视频的解码器|本機沒有可開啟這段影片的解碼器。|No decoder on this device can open this video.|この動画を開けるデコーダーがありません。
系统未报告可用的硬件编码器|系統找不到可用的硬件編碼器|No hardware encoder was reported by the system.|利用可能なハードウェアエンコーダーが見つかりません。
原压制任务的编码路径暂时不可用，请重试此任务|原有工作的編碼方式暫時無法使用，請重試。|The encoding configuration used for this job is unavailable. Retry the job.|このジョブのエンコード構成を利用できません。再試行してください。
本机无法保留此录像的原分辨率和帧率进行压制|本機無法按這段錄影的原有解像度及幀率壓製|This device can't export at the original resolution and frame rate.|この端末では元の解像度とフレームレートのまま書き出せません。
这台设备没有能够处理该录像的编解码组合|裝置找不到能處理這段錄影的編碼及解碼組合|No encoder and decoder combination on this device supports the recording.|この録画を処理できるエンコーダーとデコーダーの組み合わせがありません。
编码器未提供可写入的图像缓冲区|編碼器未提供可寫入的影像緩衝區|The encoder didn't provide a writable image buffer.|エンコーダーから書き込み可能な画像バッファーを取得できません。
编码器不支持可写入的灵活 YUV 图像|編碼器不支援可寫入的彈性 YUV 影像格式|The encoder doesn't support writable flexible YUV images.|エンコーダーが書き込み可能なフレキシブル YUV 画像に対応していません。
编码器的灵活 YUV 缓冲区尺寸不足|編碼器的彈性 YUV 緩衝區太小|The encoder's flexible YUV buffer is too small.|エンコーダーのフレキシブル YUV バッファーが小さすぎます。
已暂停压制|已暫停壓製|Export paused|書き出しを一時停止しました
写入压制分段失败|未能寫入壓製分段|Couldn't write the export segment.|書き出し区間を書き込めませんでした。
无法开始写入视频分段|未能開始寫入影片分段|Couldn't start writing the video segment.|映像区間の書き込みを開始できませんでした。
无法写入视频分段|未能寫入影片分段|Couldn't write the video segment.|映像区間を書き込めませんでした。
无法结束写入视频分段|未能完成寫入影片分段|Couldn't finish writing the video segment.|映像区間の書き込みを完了できませんでした。
编码器未能交出视频数据：{0}|編碼器未能輸出影片資料：{0}|The encoder couldn't return video data ({0}).|エンコーダーが映像データを出力できませんでした（{0}）。
编码器未能结束视频输入：{0}|編碼器未能結束影片輸入：{0}|The encoder couldn't finish accepting video data ({0}).|エンコーダーが映像入力を終了できませんでした（{0}）。
编码器未能接收 YUV 画面：{0}|編碼器未能接收 YUV 畫面：{0}|The encoder couldn't accept the YUV frame ({0}).|エンコーダーが YUV フレームを受け取れませんでした（{0}）。
编码器未能提供输入缓冲区：{0}|編碼器未能提供輸入緩衝區：{0}|The encoder couldn't provide an input buffer ({0}).|エンコーダーが入力バッファーを提供できませんでした（{0}）。
解码器无法接收视频数据：{0}|解碼器未能接收影片資料：{0}|The decoder couldn't accept video data ({0}).|デコーダーが映像データを受け取れませんでした（{0}）。
解码器未能输出视频帧：{0}|解碼器未能輸出影格：{0}|The decoder couldn't return a video frame ({0}).|デコーダーが映像フレームを出力できませんでした（{0}）。
无法读取解码器输出的 YUV 画面：{0}|未能讀取解碼器輸出的 YUV 畫面：{0}|Couldn't read the decoded YUV frame ({0}).|デコード済みの YUV フレームを読み取れませんでした（{0}）。
解码器未能释放输出画面：{0}|解碼器未能釋放輸出影格：{0}|The decoder couldn't release the output frame ({0}).|デコーダーが出力フレームを解放できませんでした（{0}）。
压制中视频格式发生了变化|影像格式在壓製期間有變|The video format changed during export.|書き出し中に映像形式が変わりました。
编码器没有保留原视频的输出尺寸|編碼器沒有保留原片尺寸|The encoder didn't preserve the source dimensions.|元の映像サイズを維持できませんでした。
编码器没有返回视频格式|編碼器沒有傳回影像格式|The encoder returned no video format.|エンコーダーから映像形式を取得できません。
编码器没有给分段生成起始关键帧|編碼器沒有為分段產生起始關鍵幀|The encoder didn't generate an initial keyframe for the segment.|区間の先頭にキーフレームが生成されませんでした。
编码器忽略了禁用 B 帧设置，无法安全合并分段|編碼器忽略了停用 B 幀的設定，無法安全合併分段。|The encoder produced B-frames despite the setting. The segments can't be safely merged.|B フレームを無効にする設定が反映されず、区間を安全に結合できません。
压制分段没有生成可播放画面|壓製分段沒有產生可播放畫面|No playable frames were produced for this segment.|この区間に再生可能なフレームが生成されませんでした。
此分段的原录像没有视频样本|這段原片沒有影像樣本|This source segment has no video samples.|元の録画のこの区間に映像サンプルがありません。
无法离线压制受保护的视频|無法離線壓製受保護影片|Protected videos can't be exported offline.|保護された動画はオフラインで書き出せません。
源视频样本过大或损坏|原片的影像樣本過大或已損毀|A source video sample is too large or damaged.|元の映像サンプルが大きすぎるか破損しています。
读取录像分段失败|未能讀取錄影分段|Couldn't read the recording segment.|録画の区間を読み込めませんでした。
解码器未能提前提交下一帧|解碼器未能預先提交下一幀|The decoder couldn't submit the next frame in advance.|デコーダーが次のフレームを先行送信できませんでした。
编码器没有返回可写入的 YUV 图像|編碼器沒有傳回可寫入的 YUV 影像|The encoder returned no writable YUV image.|書き込み可能な YUV 画像を取得できません。
编码器没有返回可提交的 YUV 缓冲区|編碼器沒有傳回可提交的 YUV 緩衝區|The encoder returned no YUV buffer to submit.|送信可能な YUV バッファーを取得できません。
编码器长时间没有返回可用缓冲区|編碼器長時間未有提供可用緩衝區|Timed out waiting for an encoder buffer.|エンコーダーのバッファー待ちがタイムアウトしました。
找不到要压制的视频轨|找不到要壓製的影像軌|Couldn't find a video track to export.|書き出す映像トラックが見つかりません。
无法清理未完成的压制分段|無法清理未完成的壓製分段|Couldn't remove an unfinished export segment.|未完了の書き出し区間を削除できませんでした。
压制分段时间有误|壓製分段的時間有誤|Invalid export segment timing.|書き出し区間の時刻が正しくありません。
视频编解码器长时间没有响应|影像編解碼器長時間未有回應|The video codec timed out.|映像コーデックの応答がタイムアウトしました。
本机解码器没有返回可合成的 YUV 图像|本機解碼器沒有傳回可供合成的 YUV 影像|The decoder returned no YUV image for compositing.|デコーダーから合成可能な YUV 画像を取得できません。
此录像分段没有可解码的视频画面|這段錄影沒有可解碼的畫面|No decodable video frames in this segment.|この区間にデコード可能な映像フレームがありません。
压制分段之间的视频格式不一致|壓製分段的影像格式不一致|The exported segments have different video formats.|書き出した区間の映像形式が一致しません。
压制分段使用了不同的编码参数|壓製分段使用了不同的編碼參數|The segments were exported with different encoding parameters.|区間ごとにエンコード設定が異なります。
已保存的压制分段没有视频轨|已儲存的壓製分段沒有影像軌|A saved export segment has no video track.|保存した区間に映像トラックがありません。
录制文件的媒体样本过大|錄影檔案的媒體樣本過大|A media sample in the recording is too large.|録画内のメディアサンプルが大きすぎます。
无法读出完整的媒体样本|無法完整讀取媒體樣本|Couldn't read a complete media sample.|メディアサンプルを最後まで読み込めませんでした。
音视频内容受保护|聲畫內容受保護|Audio or video content is protected.|映像または音声が保護されています。
没有可合成的完整分段|沒有可供合成的完整分段|No complete segments are available to merge.|結合できる完成済みの区間がありません。
源音轨格式无法写入 MP4，压制未输出无声成片|原有音軌格式無法寫入 MP4，因此沒有輸出無聲成品。|The source audio format can't be written to MP4. No silent export was created.|元の音声形式を MP4 に格納できないため、無音の動画は出力しませんでした。
已保存分段的首帧时间无效|已儲存分段的首幀時間無效|Invalid initial timestamp in a saved segment.|保存した区間の先頭フレームの時刻が無効です。
压制分段缺少起始关键帧|壓製分段缺少起始關鍵幀|An export segment has no initial keyframe.|書き出し区間の先頭にキーフレームがありません。
{0} 没有保留提交的视频帧数（提交 {1}，写入 {2}）|{0} 未有保留所有已提交的影格（提交 {1}，寫入 {2}）|{0} didn't keep all submitted frames ({1} submitted, {2} written).|{0} がすべてのフレームを保持できませんでした（送信 {1}、出力 {2}）。
原帧提交顺序错误（上一帧 {0} µs，当前 {1} µs）|原幀提交次序有誤（上一幀 {0} µs，目前 {1} µs）|Source frames were submitted out of order (previous {0} µs, current {1} µs).|元のフレームの送信順序が不正です（前回 {0} µs、今回 {1} µs）。
请选择模型并输入不超过 1200 字的正文。|請選擇模型，並輸入不超過 1,200 字的內文。|Select a model and enter up to 1,200 characters.|モデルを選び、本文を 1,200 文字以内で入力してください。
无法读取本机加密翻译配置。|無法讀取本機已加密的翻譯設定。|Couldn't read the encrypted translation settings on this device.|端末に保存された暗号化済みの翻訳設定を読み込めません。
翻译配置已变更，请重新选择后重试。|翻譯設定有變，請重新選擇後再試。|The translation settings changed. Select the profile again and retry.|翻訳設定が変更されました。プロファイルを選び直してください。
自定义请求头名称无效或属于连接保留字段。|自訂要求標頭名稱無效，或屬於連線保留欄位。|The custom header name is invalid or reserved.|カスタムヘッダー名が無効か、予約済みです。
自定义请求头名称不能重复。|自訂要求標頭名稱不可重複。|Custom header names must be unique.|カスタムヘッダー名が重複しています。
最多可添加 20 个自定义请求头。|最多可加入 20 個自訂要求標頭。|You can add up to 20 custom headers.|カスタムヘッダーは 20 件まで追加できます。
自定义请求头|自訂要求標頭|Custom header|カスタムヘッダー
请填写有效的配置名称。|請輸入有效的設定名稱。|Enter a valid profile name.|有効なプロファイル名を入力してください。
请填写有效的模型 ID。|請輸入有效的模型 ID。|Enter a valid model ID.|有効なモデル ID を入力してください。
API Key过长。|API 金鑰太長。|The API key is too long.|API キーが長すぎます。
API Key请使用单行 ASCII 字符。|API 金鑰須使用單行 ASCII 字元。|Use a single line of ASCII characters for the API key.|API キーは半角 ASCII 文字の 1 行で入力してください。
自定义请求头过长。|自訂要求標頭太長。|The custom header is too long.|カスタムヘッダーが長すぎます。
自定义请求头请使用单行 ASCII 字符。|自訂要求標頭須使用單行 ASCII 字元。|Use a single line of ASCII characters for the custom header.|カスタムヘッダーは半角 ASCII 文字の 1 行で入力してください。
无法解密本机翻译配置。|無法解密本機的翻譯設定。|Couldn't decrypt this device's translation settings.|端末内の翻訳設定を復号できません。
无法在本机加密保存翻译配置。|無法在本機加密儲存翻譯設定。|Couldn't securely save the translation settings on this device.|端末に翻訳設定を暗号化して保存できません。
翻译配置已移除，请重新选择。|翻譯設定已移除，請重新選擇。|This translation profile was removed. Select another one.|翻訳プロファイルが削除されました。選び直してください。
无法读取录像文件|無法讀取錄影檔案|Couldn't read the recording file.|録画ファイルを読み込めません。
已取消准备 FLV|已取消準備 FLV|FLV preparation canceled|FLV の準備をキャンセルしました
无法创建 FLV 播放缓存|無法建立 FLV 播放快取|Couldn't create the FLV playback cache.|FLV 再生用のキャッシュを作成できません。
无法打开 FLV 录像|無法開啟 FLV 錄影|Couldn't open the FLV recording.|FLV 録画を開けません。
可用空间不足。准备 FLV 需要大约一份原片大小的临时空间|空間不足。準備 FLV 所需的暫存空間約相等於原片大小。|Not enough space. Preparing an FLV needs temporary storage roughly equal to the source file size.|空き容量が不足しています。FLV の準備には元のファイルと同程度の一時領域が必要です。
剩余空间不足，未能完成 FLV 转封装|剩餘空間不足，未能完成 FLV 重新封裝。|Ran out of storage while remuxing the FLV.|空き容量が不足し、FLV の再多重化を完了できませんでした。
FLV 的音视频编码参数无效或不完整|FLV 的聲畫編碼參數無效或不完整|The FLV contains invalid or incomplete codec parameters.|FLV の映像・音声のコーデック設定が無効か、不完全です。
暂不支持此 AAC 音轨配置（类型 {0}、声道配置 {1}）|暫不支援這個 AAC 音軌設定（類型 {0}，聲道設定 {1}）|Unsupported AAC configuration (type {0}, channels {1}).|この AAC 設定には未対応です（種類 {0}、チャンネル構成 {1}）。
MP4 的单个索引表过大，请缩短录像分段|MP4 單一索引表過大，請縮短錄影分段。|An MP4 index table is too large. Use shorter recording segments.|MP4 のインデックスが大きすぎます。録画を短く分割してください。
转封装视频数据长度异常|重新封裝的影片資料長度有誤|Unexpected video data length during remuxing.|再多重化中に映像データの長さが一致しませんでした。
FLV 中没有可用的视频帧，录像可能尚未录制完整|FLV 沒有可用的影格，錄影可能尚未完成。|No usable video frames in the FLV. The recording may be incomplete.|FLV に使用可能なフレームがありません。録画が未完了の可能性があります。
FLV 中没有可定位的关键帧，请使用完整原片|FLV 沒有可供跳播的關鍵幀，請使用完整原片。|No seekable keyframe in the FLV. Use the complete source recording.|FLV にシーク可能なキーフレームがありません。完全な元の録画を使用してください。
本地转封装索引未写入完整，请检查剩余存储空间|本機的重新封裝索引未有完整寫入，請檢查剩餘空間。|The local remux index is incomplete. Check available storage.|再多重化のインデックスを最後まで書き込めませんでした。空き容量を確認してください。
FLV 在标签或数据包中途结束，录制文件不完整，请重新获取原片|FLV 在標籤或資料封包中途結束，檔案不完整，請重新取得原片。|The FLV ends mid-packet. Obtain a complete copy of the recording.|FLV がデータの途中で途切れています。完全な元の録画を再取得してください。
文件不是受支持的 FLV 录像（缺少 FLV 1 头）|不支援這個錄影格式（缺少 FLV 1 檔頭）|Unsupported recording format: missing FLV 1 header.|対応する録画形式ではありません（FLV 1 ヘッダーがありません）。
FLV 文件头长度无效|FLV 檔頭長度無效|Invalid FLV header length.|FLV ヘッダーの長さが無効です。
FLV 文件头的首标签位置错误|FLV 檔頭的首個標籤位置有誤|Invalid first tag offset in the FLV header.|FLV ヘッダーの先頭タグ位置が正しくありません。
暂不支持加密或扩展标签的 FLV|暫不支援使用加密或擴充標籤的 FLV|FLV with encrypted or extended tags is unsupported.|暗号化タグまたは拡張タグを含む FLV には未対応です。
FLV 标签长度不一致，录像可能损坏或被截断|FLV 標籤長度不符，錄影可能已損毀或不完整。|FLV tag lengths don't match. The recording may be damaged or truncated.|FLV タグの長さが一致しません。録画が破損または途中で切れている可能性があります。
FLV 媒体标签不完整|FLV 媒體標籤不完整|Incomplete FLV media tag.|FLV のメディアタグが不完全です。
暂不支持此 FLV 多轨或扩展视频标签|暫不支援這個 FLV 多軌或擴充影像標籤|Unsupported multitrack or extended FLV video tag.|この FLV のマルチトラックまたは拡張映像タグには未対応です。
暂不支持此 FLV 视频编码（编号 {0}），需 H.264 或 HEVC|暫不支援這個 FLV 影像編碼（編號 {0}），須使用 H.264 或 HEVC。|Unsupported FLV video codec ({0}). H.264 or HEVC is required.|この FLV 映像コーデック（番号 {0}）には未対応です。H.264 または HEVC が必要です。
暂不支持 FLV 视频编码 {0}，需 H.264 或 HEVC|暫不支援 FLV 影像編碼 {0}，須使用 H.264 或 HEVC。|Unsupported FLV video codec {0}. H.264 or HEVC is required.|FLV 映像コーデック {0} には未対応です。H.264 または HEVC が必要です。
未知的 FLV 视频数据包类型 {0}|未知的 FLV 影像封包類型 {0}|Unknown FLV video packet type {0}.|不明な FLV 映像パケット形式 {0} です。
FLV 视频帧的 NAL 长度无效，数据可能损坏|FLV 影格的 NAL 長度無效，資料可能已損毀。|Invalid FLV frame NAL length. The data may be damaged.|FLV フレームの NAL 長が無効です。データが破損している可能性があります。
FLV 中存在空视频帧|FLV 含有空白影格|The FLV contains an empty video frame.|FLV に空の映像フレームがあります。
暂不支持此 FLV 增强音轨，需 AAC|暫不支援這個 FLV 增強音軌，須使用 AAC。|Unsupported enhanced FLV audio track. AAC is required.|この FLV の拡張音声トラックには未対応です。AAC が必要です。
暂不支持此 FLV 音频编码（编号 {0}），需 AAC|暫不支援這個 FLV 音訊編碼（編號 {0}），須使用 AAC。|Unsupported FLV audio codec ({0}). AAC is required.|この FLV 音声コーデック（番号 {0}）には未対応です。AAC が必要です。
未知的 FLV AAC 数据包类型 {0}|未知的 FLV AAC 封包類型 {0}|Unknown FLV AAC packet type {0}.|不明な FLV AAC パケット形式 {0} です。
FLV 中存在空音频帧|FLV 含有空白音訊幀|The FLV contains an empty audio frame.|FLV に空の音声フレームがあります。
FLV 编码参数大小异常|FLV 編碼參數的大小有誤|Invalid FLV codec parameter size.|FLV のコーデック設定のサイズが無効です。
FLV 中途更换了编码参数，请将不同配置的录像分段导入|FLV 中途變更編碼參數，請按各段設定分開匯入錄影。|The FLV changes codec settings midstream. Import each configuration as a separate segment.|FLV の途中でコーデック設定が変わります。設定ごとに区間を分けて読み込んでください。
FLV 缺少对应的音视频编码头，可能从录像中途截取|FLV 缺少相應的聲畫編碼標頭，可能是從錄影中途截取。|Missing FLV codec headers. The file may start mid-recording.|FLV にコーデックヘッダーがありません。録画の途中から切り出された可能性があります。
此录像的帧数超出单文件索引容量|錄影的幀數超出單一檔案的索引上限|The recording has more frames than a single index can hold.|録画のフレーム数が単一インデックスの上限を超えています。
FLV 的解码时间戳发生跳变，请分段导入|FLV 的解碼時間戳有跳變，請分段匯入。|FLV decode timestamps jump. Import the recording in segments.|FLV のデコード時刻が不連続です。区間に分けて読み込んでください。
已取消准备|已取消準備|Preparation canceled|準備をキャンセルしました
无法准备这段 FLV 录像|無法準備這段 FLV 錄影|Couldn't prepare the FLV recording.|FLV 録画を準備できません。
播放前翻译 VTT 字幕|播放前翻譯 VTT 字幕|Translate VTT subtitles before playback|再生前に VTT 字幕を翻訳
跟随应用语言时，英文和日文界面会将需要翻译的 VTT 台词发送给所选服务。繁中显示在本机转换。|跟隨應用程式語言時，英文及日文介面會將需要翻譯的 VTT 字幕傳送至所選服務。繁體字在本機轉換。|When following the app language, English and Japanese send VTT lines that need translation to your selected service. Traditional Chinese conversion happens on this device.|アプリの言語に合わせる場合、英語と日本語では翻訳が必要な VTT の字幕を選択中のサービスに送信します。繁体字への変換は端末内で行います。
`;
