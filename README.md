# Modular Circuit

[![Build](https://github.com/YuYue71/modular-circuit/actions/workflows/build.yml/badge.svg)](https://github.com/YuYue71/modular-circuit/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/license-MIT-blue)](LICENSE)
![Fabric](https://img.shields.io/badge/Fabric-client-475569)

[中文](#中文) | [English](#english)

## 中文

[專案簡介](#專案簡介) | [功能](#功能) | [安裝與更新](#安裝與更新) | [使用方式](#使用方式) | [疑難排解](#疑難排解) | [建置與擴充](#建置與擴充) | [授權與來源](#授權與來源)

### 專案簡介

Modular Circuit 是 Minecraft Java 版的 Fabric 客戶端模組. 你可以在同一份清單搜尋紅石工具, 調整快捷鍵, 也能用總開關暫停功能並保留偏好. 伺服器無須安裝.

專案持續維護, 將逐步擴充模擬電路, 數位電路與訊號編碼工具, 並規劃支援更多 Minecraft 版本. 實際支援範圍以你選用的建置為準.

### 功能

- **功能管理**. 暗色毛玻璃介面, 分為視覺資訊, 輔助功能, 原版修正, 輔助工具, 通用功能與作弊功能六個分頁, 每頁是一份簡潔清單. 點功能列展開說明, 快捷鍵與設定, 外觀與進階設定預設收合. 直接打字即可搜尋全部分頁, 可拖曳右側捲軸. 在設定上按右鍵可單項重設, 滑鼠停留顯示範圍與預設值. 通用功能分頁最下方的介面區可調背景亮度, 強調色與彩虹強調色.
- **快捷面板**. 最多 6 個小面板, 只放你釘選的功能, 方便邊操作角色邊開關. 在設定畫面的功能列點圖釘, 選擇放進哪個面板 (每個最多 20 個功能), 再到通用功能分頁綁定 **游標模式** 鍵 (獨立的功能, 所有面板共用的游標鍵, 也用來操作方塊資料編輯器): 按住時所有面板與滑鼠游標一起出現, 仍可移動, 視角暫停轉動, 放開全部一起消失. 左鍵開關功能或開啟工具, 右鍵展開常用設定 (開關, 滑桿, 選項與顏色), **詳細** 開啟完整設定. 拖曳列可排序或移到另一個面板, 拖曳標題可移動該面板, 點標題可收合. 面板名稱在 **快捷面板** 設定的 **面板名稱** 區自訂. 打開 **快捷面板** 可讓面板常駐畫面. 兩個快捷鍵預設都不綁定.
- **視覺資訊**. 各項疊加顯示預設關閉. 在設定中調整顯示方式, 按 F1 可暫時隱藏. 每項的文字背景不透明度可獨立設定為 0-100%, 0 會隱藏底色並保留文字. 紅石有資訊疊加控制, 訊號路徑追蹤, 計劃刻優先級, 活塞推動預覽, 更新範圍, 準連接偵測 (QC); 資料編輯器有方塊, 實體與物品資料編輯器. 疊加與標記有疊加層圖例, 疊加層聚焦, 方塊高亮, 選擇性渲染, 方塊面方位與位置標記; 環境與預測有生怪光照等級, 伏聆振測器範圍, 流體流向, 通道與孔洞掃描, 生態域範圍, 投射物軌跡, 重力方塊落點預覽, 爆炸範圍預覽與運動向量; 實體與物品有實體資訊, 物品提示擴充與容器物品高亮.
  - 獨立開啟 準連接偵測 (QC)後, 指向活塞, 發射器或投擲器時, 紫框標出可能透過 QC 供電的位置. QC 有訊號時仍可能需要方塊更新才會觸發.
  - 指向活塞或活塞頭預覽下一次伸縮. 綠框為推拉方塊, 藍框為黏連方塊, 紫框為新占用位置, 黃框為將破壞的方塊, 紅框為阻擋. 預覽依目前結構推估, 不考慮短脈衝等時序變化.
  - **方塊資料編輯器**. 任何人都能查看, 修改需要 2 級權限 (單人遊戲開啟作弊, 或伺服器管理員). 畫面一側的面板列出準星所指方塊或指定座標方塊的方塊狀態與方塊資料 (NBT), 就像有介面的 F3+I, 名稱跟隨遊戲語言, 值維持原樣, 並列出這個方塊所有能改的項目: 方塊狀態點一下切換, 數值直接輸入 (欄位下方會提示該怎麼填), 箱子這類容器的物品格子可按 **手上** 放入手上的物品, 清單可增刪項目, 也能切到原始文字分頁直接修改, 或貼上 F3+I 複製的指令. 方塊下方另有唯讀的紅石讀值: 收到的充能 (強充能或弱充能, 依原版規則) 與元件的標稱延遲 (GT 與 RT). 容器訊號小工具會為箱子, 漏斗等容器寫好剛好達到目標訊號的物品. 套用時以原版的 setblock 與 data 指令逐條送出, 送完再讀回結果; 還原可放回第一次套用前的樣子.
  - **實體資料編輯器**. 任何人都能查看, 修改需要 2 級權限. 畫面一側的面板列出準星所指實體的資料 (NBT), 就像有介面的 /data get entity, 名稱跟隨遊戲語言. 單人遊戲, 自己開的區域網路世界或有權限時看得到完整資料; 在其他伺服器沒有權限時, 只看得到伺服器傳給所有玩家的部分 (位置, 生命值, 名稱與裝備等). 列表列出這種實體所有能改的項目 (目前沒有的淡色顯示): 無敵, 無 AI 這類開關點一下切換, 效果可搜尋新增, 手持物品與裝備按 **手上** 放入你手上的物品, 乘客可從生物清單選取並當場召喚騎上, 名稱用 & 代碼加粗體與顏色, 不必寫 JSON. 切換開關, 按按鈕與在欄位按 Enter 會立即送出 (可在設定關閉 **立即送出**), 只送出改過的鍵; 玩家的資料不能改.
  - **物品資料編輯器**. 開啟背包, 箱子等容器畫面時, 旁邊的面板顯示滑鼠所指物品的資料 (NBT). 自己物品欄的物品可以修改: 創造模式直接替換, 不需要權限; 生存模式需要 2 級權限, 以一條 /item 指令送出. 列表列出這種物品所有能改的項目, 名稱與說明用 & 代碼加粗體與顏色, 附魔可搜尋新增, 箱子, 界伏盒這類方塊物品可改放下後的內容物, 盔甲座, 生怪蛋這類物品可改產生的實體 (例如盔甲座的手臂). 按住 **游標模式** 鍵再左鍵點物品可鎖定那一格. 容器裡的物品是唯讀的. **複製成指令** 會複製成一條 /give 指令. 這三種編輯器的面板都能拖動標題列移到別處, 拖動底邊拉長, 按右鍵恢復原狀.
  - **實體資訊**. 實體標籤固定於頭頂, 半徑獨立設定. 座標可選關閉, 瞄準目標或全部, 預設兩位小數, 以小字排在名稱下方, 標籤之間不重疊, 靠得很近的相同實體可合併成一個標籤並標示 ×N. 自身 ID 在第一人稱顯示於左上角, 第三人稱顯示於頭頂. 顯示已載入的實體, 可只看掉落物. `#1001 G1 x3` 代表遊戲執行期 ID 1001, 四分組 1, 堆疊 3 件. G0-G3 為 ID 除以 4 的餘數, 可單獨篩選. 設定中可開啟近靜止掉落物的移動相位 P = (實體年齡 + ID) % 4, P0 符合該項週期判斷. 單人使用最近伺服器快照, 多人 ~P 依本地年齡估算. ID 可跳號, 重新載入可能改變. 不代表合併或漏斗吸取順序. 開啟周圍實體數量後, 左上角以一行小字依類型統計半徑內的實體 (不含自己).
  - 方塊面方位貼在準星所指方塊的四個側面.
  - 有畫框的疊加功能可各自選擇完整外框, 虛線框, 角落框, 半透明填色或縮小內框, 顏色可用原色, 自訂顏色或 RGB, RGB 可選循環閃爍, 平滑循環, 呼吸燈, 閃爍, 波浪或跳色等效果並調整變換速度, 並可加上發光效果. 疊加層圖例列出正在繪製的功能, 疊加層聚焦快捷鍵可輪流突顯其中一個並淡化其他. 通用功能分頁的通用視覺外觀可一次調整所有疊加的不透明度, 背景, 穿牆, 框型, 顏色, RGB 效果與速度, 發光與線寬; 各功能的外觀設定也能各自調整線寬, 實體資訊的引導線等細線也能加粗. 加粗的外框在轉角處會接合, 相鄰方塊共用的邊只畫一次.
  - 環境與預測類功能全部依客戶端已載入的資料推估.
- **輔助功能**. 穿透實體挖掘, 偽潛行, 自動騎乘, 液體表面放置, 視角鎖定, 終界使者對視防護, 自動不死圖騰, 副手快速切換與鞘翅 / 胸甲切換 (自動展開鞘翅列在它底下, 仍是獨立開關). 採集有空中放置 (不需授權), 定點重複挖掘與連鎖挖掘 (生存模式可用). 工地與範本有液體填充, 防生怪鋪設 (先預覽, 可選擇方塊種類, 按鍵確認後放置), 告示牌範本, 自動寫書 (在遊戲內管理文稿, 檔案放在 `config/modular_circuit/books/`) 與自動命名牌. 另有自動釣魚, 音符盒演奏 (文字樂譜, NBS 與 MIDI, 支援音名, 和弦記號與琶音, 音域外的音自動換樂器或移八度, 在遊戲內管理與轉檔歌曲, 每首歌可調整各聲部的樂器或靜音, 可從背包建造音符盒舞台, 另有可疊加或分割樂器的鋼琴鍵盤可親手彈奏; 以封包直接調音與演奏, 只能在生存模式), 翻箱倒櫃與靈魂出竅. 自動施工不會碰紅石元件.
  - **翻箱倒櫃** (原名容器搜尋). 設定要找的物品後 (輸入物品名稱或 ID, 或手持物品按快捷鍵設定), 經過時就會穿牆標記裝有該物品的容器, 界伏盒與收納袋內的物品也會計入. 單人遊戲與 LAN 主機直接讀取整合伺服器. 在你擁有 2 級權限的伺服器上, 以 F3+I 相同的方式查詢方塊 NBT, 不會有聲響. 其他伺服器只能記住你打開過的容器, 另有選用的自動開啟, 會逐一開關約 5 格內的容器, 每個只開一次, 在同一次連線中走遠或去其他維度再回來也不重開 (預設關閉; 其他玩家看得到箱蓋動作, 豬布林會生氣, 反作弊可能偵測). 搜尋半徑最多 64 格, 從未打開過的戰利品箱屬於未知.
  - 靈魂出竅讓視角離開身體自由飛行, 移動鍵可操控鏡頭或身體, 左右鍵由身體對鏡頭或身體的準星執行.
- **原版修正**. 互動防誤觸, 無水激流 (沒有水或雨也能使用激流三叉戟, 落地時照常受摔落傷害), 方塊同步校驗 (標記已破壞但伺服器尚未確認的方塊), Boss 血條合併, 名稱替換, 音效過濾, 隱藏畫面效果, 伽瑪值覆寫, 傳送門內介面與關閉音階盒調音 (右鍵照樣發聲並觸發偵測器, 音高不變).
- **輔助工具**. 紅石示波器 (訊號邊緣通知列在它底下, 另有事件時間軸), 優先級排列產生器, 進制與位元計算器, 時脈頻率計算器, 容器訊號計算器, 珍珠炮計算器, 訊號編碼與多工, 比較器鏈模擬與邏輯化簡器 (另有真值表與卡諾圖).
- **通用功能**. 快捷面板, 游標模式, 指令巨集 (為常用指令命名, 錄製組合鍵並設定使用範圍和執行前確認), 指令輪盤, 自動重連 (封禁, 白名單與踢出不重連), 防閒置踢出, TPS 監視, 連線診斷紀錄, 效能監視 (列出各功能每秒耗時) 與通用視覺外觀.
- **作弊功能**. 改變原版移動, 戰鬥與施工規則的功能集中在這個分頁. 是否顯示只看你的權限等級, 和世界或伺服器的其他設定無關: 權限等級低於 2 時 (一般玩家是 0, 2 級起可以使用 /gamemode 這類指令), 整個分頁會隱藏, 搜尋, 快捷鍵分頁與快捷面板裡也看不到, 裡面的功能暫停, 開關與快捷鍵都保留, 拿到 2 級以上的權限後自動恢復. 在聊天欄輸入 `/Modular_Circuit CheatingRestrictions false` 可關閉這個限制, 權限不足也能使用, 輸入 `true` 重新開啟; 設定會保留到下次修改. 這個指令只在你的客戶端執行, 不會送到伺服器.
  - 移動. 飛行, 鞘翅巡航 (水平與垂直速度最高 50 格/刻; 伺服器端的滑翔即將撞牆時會先結束那次滑翔, 短暫下墜後自動重新展開, 貼著牆滑翔不受影響, 不開免疫摔落傷害也不會受撞擊傷害, 陡峭俯衝除外, 伺服器上定格面向約 2 格內的牆時也偶爾會撞傷; 另有定格模式: 沒按鍵時停在空中, 開著介面也一樣, 只隨方向鍵, 跳躍與潛行移動, 最高 50 格/刻; 伺服器上鞘翅仍在滑翔, 照常耗損, 也不會因浮空被踢, 滑翔被結束後定格會立刻重新展開; 單人遊戲不會因浮空踢人, 定格會直接結束伺服器端的滑翔, 不會撞牆受傷, 鞘翅也不耗損; 在伺服器上由伺服器限速保持在原版移動檢查之內; 滑翔或定格時快速雙擊跳躍可收起鞘翅, 之後的墜落到落地前都受保護), 激流加速, 免疫摔落傷害, 防擊退, 移動加速 (倍率最高 255, 不會拉寬視角), 爬牆, 自動上階 (高度最高 255), 跳躍加高 (最高 255 格), 水上行走 (可加上岩漿或所有液體), 免疫減速 (蜘蛛網, 甜漿果叢, 細雪, 靈魂沙, 蜂蜜與史萊姆), 無視液體阻力 (在水底以陸地速度行走) 與短距瞬移 (按一下立刻移動最多 64 格, 可選穿過方塊). 免疫摔落傷害是獨立功能, 也可防止鞘翅撞牆傷害; 飛行, 鞘翅巡航, 激流加速與爬牆會自動防摔, 不需另外設定.
  - 戰鬥. 碰撞箱擴展, 殺戮光環, 自動暴擊, 輔助瞄準, 自動終界水晶, 自動床爆與自動重生錨. 殺戮光環的範圍最高 6 格, 可選擇一次攻擊範圍內所有目標. 輔助瞄準可個別啟用弓, 弩, 三叉戟與雪球, 雞蛋, 終界珍珠, 藥水, 經驗瓶, 依原版逐刻彈道並預判目標移動, 目標很多時仍能鎖定. 戰鬥功能不需要伺服器支援. 爆炸類會拒絕對自己傷害過大的位置.
  - 施工與採集. 自動搭路 (會預測落腳處, 兩側皆為空氣也能銜接), 快速使用 (按住重複放置與破壞, 不受原版間隔限制; 弓, 弩與三叉戟依蓄力時間自動放出, 已取代快速連射), 觸及距離, 隔牆開箱與加速挖掘 (可縮短連續挖掘的冷卻, 單人遊戲的挖掘加速最高 128 級).
  - 其他. 客戶端加速 (整體加快遊戲時間: 單人遊戲整個世界一起加速, 多人只加速客戶端, 挖掘方塊時維持 1.4 倍), 操作錄製與回放, 自動登出, 飢餓減緩與狀態效果保存. 飢餓減緩只靠客戶端; 狀態效果保存只在單人遊戲或自己開的區域網路世界有效.
- **弱網防護**. 背包交換等待伺服器確認, 連續被伺服器拉回時停止移動修正並保留防摔, 巨集指令在伺服器上自動節流.
- **介面語言**. 跟隨 Minecraft 語言設定, 提供繁體中文, 簡體中文與英文. 缺少翻譯的項目使用英文.
- **開發者介面**. 以原始碼註冊開關型, 按住型或單次執行的功能, 共用設定, 快捷鍵和管理介面.

### 安裝與更新

1. **確認遊戲實例**. 在啟動器查看你要使用的 Minecraft 版本與模組載入器. 同一台電腦的不同實例可以使用不同版本.
2. **選擇相符的檔案**. 在 [Releases](https://github.com/YuYue71/modular-circuit/releases) 查找符合該實例的 JAR. 若尚無合適的發行檔, 可在 [GitHub Actions](https://github.com/YuYue71/modular-circuit/actions/workflows/build.yml) 選擇本庫成功的建置, 核對該次提交支援的遊戲版本後下載並解壓縮 `modular-circuit` 產物. 也可以自行建置.
3. **核對相依需求**. 依所選檔案的發行說明或 JAR 內的 `fabric.mod.json` 查看 `depends`. 使用與該遊戲版本相容的 Java, [Fabric Loader](https://fabricmc.net/use/installer/), [Fabric API](https://modrinth.com/mod/fabric-api) 和 [MaLiLib](https://modrinth.com/mod/malilib). 從原始碼建置時, 請查看對應提交的 [模組宣告](src/main/resources/fabric.mod.json) 和 [建置設定](gradle.properties).
4. **安裝到客戶端**. 關閉遊戲, 將模組 JAR 和所需的前置模組放進該實例的 `mods` 目錄. Prism Launcher 使用者也可以在實例的模組頁面加入檔案. 請勿將原始碼壓縮檔或 `-sources.jar` 當作模組安裝.
5. **進入世界驗證**. 輸入 `/modularcircuit`. 若能看到管理清單, 就可以選取工具開始使用.

Release 標籤對應 Minecraft 版本. 同一頁可有多個模組版本, 請依說明選用一個 JAR.

**更新時**先備份 `config/modular_circuit/`, 再停用或移出舊 JAR. 每個實例只保留一份啟用的 Modular Circuit. 跨遊戲版本更新時, 建議先複製實例測試, 並重新核對所有相依需求. 版本變更可查閱 [CHANGELOG](CHANGELOG.md).

**只需客戶端**. 所有功能只靠本模組運作, 伺服器不需安裝任何元件, 也不需授權. 2.0 移除了 1.5.1 的選用伺服端元件, 伺服器上的 `modular-circuit-<版本>-server.jar` 與 `config/modular_circuit/server.json` 可以刪除. 在專用伺服器使用飛行時, 伺服器需在 `server.properties` 設定 `allow-flight=true`, 否則原版會因飛行踢出. 伺服器自身的檢查與反作弊插件仍然有效, 請只在自己或允許的伺服器使用移動與戰鬥功能.

### 使用方式

| 預設操作 | 用途 |
| --- | --- |
| `Y + C` | 按住 Y 再按 C, 開啟管理清單 |
| `Y` | 單按 Y 再放開, 暫停或恢復功能, 保留個別設定 |
| `/modularcircuit` | 使用客戶端指令開啟清單, 適合快捷鍵衝突時使用 |

點功能列可展開說明, 快捷鍵與設定, 底部的 **說明** 可看完整介紹與用法. 點選快捷鍵欄位, 按下組合鍵後放開即可儲存. 錄製時按 `Backspace` 清除, 按 `Esc` 取消. 右鍵設定項可單項重設. 自動化的時間設定一律以毫秒計, 可輸入 `250`, `250ms`, `2gt`, `1rt` 或 `0.5s`, 舊版以刻或秒儲存的設定會自動換算. 按住移動等遊戲按鍵時, 快捷鍵也會觸發. 右上角的重設圖示只重設目前分頁已修改的功能, 重設前會再次確認. 毛玻璃背景可在 **通用功能** 分頁最下方關閉, 搭配光影顯示異常時使用.

#### 綁定指令

在功能清單或快捷鍵頁面點選按鍵旁的模式按鈕即可輪換. **切換** 保持開關狀態. **按住** 暫時啟用, **反向按住** 暫時停用, 放開恢復原狀. **按下** 與 **放開** 各觸發一次. **雙擊** 要在 300 毫秒內按兩次. 每項只列適用模式. 工具選按住時放開會關閉, 選切換時再按同一組合鍵會關閉. 建議工具使用含修飾鍵的組合, 避免輸入時誤觸.

**使用指令輪盤**

1. 啟用 **通用功能 > 指令巨集**. 展開設定後在 **指令輪盤** 子列綁定快捷鍵, 預設未綁定.
2. 點 **編輯指令與輪盤格位** 旁的 **開啟** 新增或編輯指令, 填入分頁名稱並點 **位置** 選擇格位. 第 1 格在正上方, 順時針排列. 同一筆可同時綁定直接快捷鍵, 也可以只選輪盤位置. 直接指令提供按下, 放開與雙擊, 長按不會連發.
3. 回到遊戲按住輪盤快捷鍵, 移動滑鼠選擇, 放開執行. 切換模式下可左鍵點選或再按一次快捷鍵. 滾輪或左右方向鍵換頁. 回到中央放開, 右鍵或 Esc 取消. 指令範圍與執行確認設定同樣適用.
4. 設定中可調整 4, 6, 8, 12, 16 格, 大小, 背景, 取消半徑, 名稱, 預覽, 音效和滾輪. 縮減格數會隱藏超出範圍的位置, 保留原配置. 可編輯既有格位並確認交換位置.

**指令巨集**

新增或編輯指令時點 **巨集**. 每行一步, 指令可省略開頭的 `/`. 空行和以 `#` 開頭的註解行會略過. 編輯框最多 65536 字元, 每份最多 128 個有效行. 每條指令不含開頭的 / 最多 255 字元, @message 後的本機文字最多 1024 字元. 點上方模式按鈕切換, 再點 **套用**. 設定名稱, 頁面與格位或直接快捷鍵後 **儲存**. 指令以明文保存在本機, 請勿輸入密碼.

- **全部執行** 依序執行各步驟. **間隔執行** 在兩條伺服器指令之間額外等待 1-72000 個客戶端遊戲刻, 預設 10. 再次觸發同一巨集或輸入 `/modularcircuit cancel` 可取消剩餘指令. 停用功能, 切換世界或斷線也會停止.
- **逐次輪替** 每次觸發發送下一條, 到底後回到第一條. **隨機執行** 每次抽一條. **填入聊天框** 只填入第一條, 由你決定是否送出.
- 客戶端無法保證伺服器在同一刻完成所有指令. 伺服器可能限速或拒絕個別指令, 已發送的指令不會回滾. 請依伺服器規則設定間隔.
- 編輯指令時按 TAB 補全指令與 @ 控制行. 說明列會解釋游標所在的參數, 列出可接的關鍵字 (含 Carpet 等模組指令), 並說明原版指令與子指令. 執行前可預覽指令的影響範圍, 送出後會標示範圍並附上伺服器回應.

**全部執行** 和 **間隔執行** 支援本機控制語法. 點 **語法** 查看範例. 控制行不加 `/`, 也不會傳給伺服器.

- `@wait 20` 等待 20 GT. 也可寫 `@wait 10gt`, `@wait 5rt`, `@wait 2s` 或 `@wait 500ms`. 使用正整數, 1 RT = 2 GT, 1 秒換算 20 GT, 毫秒向上取整到整刻. 每次限 1-72000 GT. 固定間隔 10 GT 加上 `@wait 20` 共等待 30 GT.
- `@repeat 3` 到 `@end` 之間的步驟執行 3 次. 限 1-64 次, 區段不可留空或巢狀. 展開後含控制動作最多 256 步, 至少要有一條指令或訊息.
- `@message 文字` 只在本機聊天欄顯示訊息. `@stop` 結束整份巨集.

以下範例每隔 1 秒在本機顯示一次提示, 共 3 次.

```text
@repeat 3
@wait 1s
@message 測試
@end
```

在 **通用功能 > 指令巨集** 開啟開關, 展開設定, 開啟指令編輯器後選 **新增**. 輸入名稱與指令 (例如 `/time query daytime`), 點 **未綁定** 錄製組合鍵並儲存. 回到遊戲後按組合鍵, 確認才會送出. 功能清單那一列的快捷鍵控制整組綁定的開關.

新增時預設限目前世界或伺服器, 可改為所有單人世界或不限範圍. 可逐筆關閉確認. 伺服器未列出的指令仍會詢問, 能否執行由伺服器決定. 模組會檢查內部組合鍵衝突. 指令以純文字保存在 `config/modular_circuit/commands.json` 和備份中, 請勿填入密碼. 重設開關會保留清單, 可在設定內逐筆刪除.

#### 試用計算工具

- **輔助工具 > 進制與位元計算器**. 輸入 `(0xF + 0b1) * 3 >> 1` 按 Enter, 十進位結果為 24. 點 HEX 會顯示 `0x18`. 位元運算限整數, `^` 代表 XOR, 小數結果以十進位呈現. 上下鍵回看本次遊戲的算式.
- **輔助工具 > 時脈頻率計算器**. 輸入週期 8 GT, 工作週期 25%, TPS 20, 可得到 2.5 Hz, 高電位 2 GT, 低電位 6 GT. 點選輸入欄旁的單位切換計算方式. TPS 是手動設定的假設值.
- **輔助工具 > 容器訊號計算器**. 點容器名稱切換種類. 依每組上限輸入物品總數, 例如在 27 格箱子的上限 64 欄填 124, 輸出為 2. 將目標調到 2, 其餘兩欄留空或填 0, 可得 124-246 個. 點反推按鈕可換欄, 套用最少數量會取代該欄. 假設同欄可合併堆疊, 未模擬熔爐等特殊槽位的放入限制.
- **容器訊號計算器 > 強模**. 填寫單一物品的正常堆疊上限 (1-64), 每格實放上限 (1-127), 總物品數和目標. 例如 27 格木桶, 正常上限 1, 每格 64, 總數 1728 時輸出 897. 反推按順序填滿各格, 最後一格可放餘數. 僅模擬數值, 不會產生物品或驗證取得方式.
- **輔助工具 > 訊號編碼與多工**. 點左側格式切換輸入. 右上位寬填 0 自動選擇 (至少 4 位), 或指定 1-31 位. 多路拆合每路 0-15, 高位在左, 例如 897 拆成 `3,8,1`. One-Hot 從右側第 0 位起算, 超出畫面時以 `@897` 標示亮起位置, 超過 128 路時也用此格式複製. 長結果可懸停在複製按鈕查看.
- **輔助工具 > 比較器鏈模擬**. 可串接 1-32 級. 點每級模式切換比較或減法. 例如後方 29, 左側 15, 右側 0, 減法輸出 14. 每級輸出傳至下一級後方, 僅計算穩態, 不處理延遲和回授.

#### 追蹤訊號與更新順序

- **視覺資訊 > 方塊高亮**. 選電路, 容器, 路徑或自訂方塊, 可同時篩選朝向, 強度, 延遲, 鎖定及露出表面. 可合併已開啟的訊號路徑. 青色代表路徑, 紫色代表鎖定, 橙色代表容器, 綠色代表中繼器或比較器. 預設穿透方塊顯示. 半徑 1-255 格, 依區段掃描並略過沒有目標方塊的區段, 只涵蓋已載入區塊. 框數上限 64-8192 (預設 2048), 由近到遠保留, 另顯示符合總數. 雙箱計一次, 不讀取內容.
- **視覺資訊 > 實體資訊**. 可選碰撞箱輪廓或立體框, 依類別與相機視線篩選, 顯示距離, 精確座標, 所有者名稱與掉落物的丟出者. 所有者名稱依序取自玩家清單, 本機名稱快取, 單人伺服器與可關閉的 Mojang 查詢, 都沒有時顯示 UUID 前 8 碼; 丟出者在單人遊戲為準確值, 在伺服器上依物品出現位置估算. 引導線為 1 像素細線並隨距離淡出, 優先連接範圍內最近的符合對象, 數量與距離可調.
- **視覺資訊 > 爆炸範圍預覽**. 瞄準 TNT, 苦力怕, 終界水晶, TNT 礦車, 非地獄的已充能重生錨或非主世界的床, 依原版規則標出會被破壞的方塊. 紅色必定破壞, 黃色視隨機射線可能破壞, 標記為半透明面加 1 像素邊線.
- **視覺資訊 > 更新範圍**. 瞄準紅石元件, 或切換為附近模式, 顯示它狀態改變時送出方塊更新 (NC, 橙) 與形狀更新 (PP, 藍) 的位置, 以及它讀取的位置 (IN, 紫, 含準連接), 黃框為更新盒. 規則依原版 1.20.4 程式.
- **視覺資訊 > 位置標記**. 開啟並在設定內綁定標記快捷鍵. 選擇點, 方框或水平圓, 設定名稱和顏色, 瞄準方塊按鍵放置. 方框需要兩角, 指向空氣按鍵取消選角. 再對起點按鍵移除. 每個維度最多 64 筆, 離線清空.
- **視覺資訊 > 選擇性渲染**. 在設定中選紅石電路, 模擬電路, 機械結構, 物流系統, 全礦物, 訊號路徑或自訂方塊 ID (例如 `repeater,comparator`). 路徑預設需要另開訊號路徑追蹤並指向目標. 可只顯示所選, 隱藏所選, 或把其餘方塊半透明化. 範圍預設為 **無限**. 也可跟隨玩家所在方塊 (各軸 1-32 格, 預設 32), 固定在啟用位置, 或輸入兩角絕對座標 (每邊最多 65 格). **全礦物** 包含一般與深層礦石, 地獄金礦, 地獄石英礦及遠古深淵殘骸. 另辨識 ID 結尾為 `_ore` 或具常用 c/forge 礦石標籤的模組方塊. 如需看見埋藏礦石, 選只顯示所選並關閉僅露出表面. 選擇 **無限** 可套用至所有已載入與後續載入的區塊. 進出無限範圍會重建地形網格, 可能短暫掉幀. 僅露出表面要求至少一面鄰接非不透明方塊. 關閉設定套用, 按住停用可暫時還原. 只改畫面, 隱藏方塊仍有碰撞和互動. 半透明預覽限相機各軸 16 格內的模型表面, 最多 8192 個四邊形, 不重畫流體或特殊方塊實體. 請遵守伺服器規則.
- **視覺資訊 > 實體資訊 > 掉落物合併範圍**. 顯示掉落物碰撞箱水平各延伸 0.5 格的搜尋範圍. 其他物品的碰撞箱相交仍需通過物品種類, 資料, 數量及擁有者等檢查.
- **輔助工具 > 容器訊號計算器**. 在設定中啟用即時預覽, 開啟箱子, 界伏盒, 漏斗, 投擲器, 發射器, 熔爐或釀造台時, 物品欄標題旁顯示等效訊號. 不計玩家背包或游標, 虛擬選單的數值不代表實體方塊輸出.
- **路徑規模**. 預設 65535, 可設 8 到 2147483647. 舊版預設 256 會改用新預設. 分刻追蹤已載入區域, 記憶體不足時提早停止. 每幀最多繪製 4096 個節點和 4096 個箭頭. 充能實心方塊可驅動機構, 紅石粉不能透過實心方塊再推動另一段粉. 動力鐵軌與觸發鐵軌依原版規則連接, 最多傳到受電鐵軌後第 8 條, 鐵軌連通不表示訊號一定可達. 偵測器鏈追蹤可在設定中開關, 關閉時偵測器只視為訊號源.
- **視覺資訊 > 訊號路徑追蹤**. 指向起點, 在設定中切換正向或反向. 顏色區分起點 (黃), 分支 (綠) 與可能回授 (粉). 帶電模式追蹤相鄰紅石粉逐格衰減及可讀輸出; 開啟偵測器鏈時也會經過未通電的偵測器, 以橘色標示可能的脈衝路徑. 單人開啟路徑更新順序時, 灰色保留未帶電路段. 單人遊戲先指向起點再觸發, N 為鄰居回呼, W 為方塊狀態寫入. N123:4x2 表示第 123 GT 首次回呼為路徑內第 4 個事件, 共 2 次. 兩種事件共用每刻序號. 只顯示實際捕捉到的事件, 改變起點或路徑會重新監測. 數字表示目前讀值, `?` 表示未知, `...` 表示掃描中或已達上限. 這是依當前方塊狀態推算的局部路徑, 不涵蓋所有隔方塊讀取, QC 或瞬間變化.
- **視覺資訊 > 計劃刻優先級**. 指向中繼器或比較器查看預期優先級 `~P` 與條件. 同一執行刻中較小的優先級數字先處理. 單人遊戲另顯示整合伺服器已排程的對應方塊刻, 例如 `已排程 P-1 +2 GT`. 每次只檢查目標區塊佇列中至多 4096 筆, 短暫排程可能在取樣間隔內完成. 活塞的方塊事件另行標示.
- **訊號路徑追蹤 > 鄰近更新標記**. 單人遊戲先瞄準再觸發. `#` 是所指來源的直接鄰居回呼 (最多 32 次), `M` 是半徑 8 格內鐵軌與紅石粉狀態寫入的微時序 (最多 128 次, 包含放置與形狀變化). 兩者各自以最近發生事件的 GT 編號, 請先核對刻數. 多人無伺服器實測資料. 設定中可開啟 `~` 六向參考, 不代表實際電路順序.

#### 檢查布林邏輯

在 **輔助工具 > 邏輯化簡器** 的真值表或卡諾圖中選 2-4 個變數, 輸入 `A&B | A&!B` 並套用, 最簡式為 `A`. 支援括號, NOT `!`, AND `&`, XOR `^`, OR `|`. 也能直接點格子輪換 0, 1 和 X (任意值). 用自動圈選檢查最簡乘積和式, 或在選格模式逐一點選再加入群組. 允許跨邊界相鄰, 每組須覆蓋至少一個 1 且不可包含 0. 切換變數數量會清空表格.

#### 記錄與重播操作

1. 在 **作弊功能 > 操作錄製與回放** 按開始記錄或追加記錄. 再次開啟同一面板會停止錄製或暫停重播. 可綁一組快捷鍵. 記錄位置, 朝向, 物品與客戶端刻間隔, 右鍵記錄操作意圖.
2. 開啟重播面板檢查順序, 選擇單步, 單次或循環及速度. 相對座標以開始重播時的玩家方塊位置平移. 先在測試世界確認, 重播會實際互動, 消耗物品或破壞方塊. 遵守伺服器規則, 僅匯入可信檔案.
3. 回到錄製起點附近, 確認路線安全. 飛行路段可在伺服器已允許飛行時自動起飛, 權限不足會暫停. 暫停時不會在空中強制關閉飛行. 設定預設啟用移動和自動選物. 重播用原版按鍵輸入跟隨路點, 優先選原快捷欄格位, 再按物品 ID 和資料搜尋其他快捷欄格位, 不搬動背包物品或代換副手. 新記錄預設嚴格比對 NBT, 包括附魔與耐久. 舊步驟僅比對 ID. 匯入與匯出在背景執行, 可取消, 請等候完成才退出遊戲. 手動移動可暫停. 最早的序列沒有移動資料. 路點也佔用記錄上限, 飛行和跳躍受地形與遊戲物理影響. 若距離, 目標, 面向或手持品不符會暫停. 破壞限創造模式或可瞬間破壞的方塊. 每客戶端刻最多一個動作. 開啟重播面板可暫停, 關閉總開關會停止.
4. 設定中可設定記錄上限 1-2147483647, 預設 2048. 長序列使用磁碟暫存, 容量與處理時間視裝置而定. 離開前以新檔名匯出到 `config/modular_circuit/sequences/`. 匯入會取代目前序列, 不會自動播放.
5. 送出前目標或物品尚未同步時最多重試 3 次. 送出後等待原版回應與可觀察變化, 不重送. 逾時或無法驗證時停止, 請先核對現場再繼續. 斷線取消, 重連不自動恢復. 等待回應會拉長實際間隔.

#### 紅石示波器

為工具綁定快捷鍵後, 指向元件開啟, 選擇 C1-C4 並固定目標. 逐個設定探針後按開始. 可選自動, 比較器類比值或一般受電, 並切換數值波形與邏輯高低位. 調整探針或來源會清空歷史並停止取樣. 關閉面板後繼續取樣, 切換世界或關閉總開關會清除探針與歷史.

每客戶端刻取樣一次, 保留最近 4096 筆. 選擇通道及觸發閾值, 上升沿或下降沿觸發後再取樣 32 筆自動暫停. 游標可查值, T 為週期, W 為高電位脈寬, 通道差為下一通道減目前通道的最近上升沿時間. 缺值留空. 封包延遲, 估算值與同刻內的變化會影響讀值. CSV 存在 `config/modular_circuit/scope/`.

**事件時間軸**. 開始取樣後按 **事件**. 單人模式顯示探針的方塊寫入, 鄰居更新 (來源 -> 目標), 計劃刻與方塊事件的請求, 處理及結果 (類型/資料). GT:序號只計該遊戲刻內觀察到的事件. 請求可能被合併. <- # 指向執行中的上層事件, 並非完整因果鏈. 本機取樣另列邊沿及脈寬, CT# 對應波形取樣序號, 單人事件與 TIS 文字以接收時的下一筆取樣編號對照, 不代表伺服器時間. 點行切換書籤, 懸停查細節. 暫停後可依來源或通道翻頁. 最近 2048 筆與書籤僅存在記憶體, 清除歷史時一併移除. CSV 仍只匯出波形.

**輔助工具 > 紅石示波器 > 訊號邊緣通知**. 與示波器共用探針及閾值. 可選上升沿, 下降沿, 高電位脈寬和無邊沿逾時 (0 關閉, 每段只提示一次). 提示每 10 客戶端刻合併. 選配 [Carpet TIS](https://carpet.tis.world/docs/loggers#microtiming) 需自行在支援的伺服器訂閱 `/log microTiming`, 開啟訊號邊緣通知及 TIS 文字回報. 僅收錄格式相符的系統文字, 不自動傳送指令. 文字未驗證且不綁定通道, 請選全部探針查看.

#### 如何閱讀元件時序

在 **方塊資料編輯器** 指向元件, 紅石讀值的 **延遲** 同時顯示 GT 與 RT. 1 RT 等於 2 GT. 活塞顯示完整動作, 滑鼠停在延遲上可看細部階段. 活塞從第一次移動開始計數, 第一次移動可能與觸發同刻發生. 短脈衝中斷動作時, 實際時序可能不同.

脈寬表示訊號維持時間, 檢查表示重新取樣的間隔, 冷卻表示再次操作前的等待時間. 例如漏斗的冷卻從成功傳輸後開始. 標籤顯示一般運作條件下的標稱值, 無法預報下一次伺服器更新.

#### 試算一組排列

1. 開啟優先級排列產生器, 把輸入欄改成 `A,B,C`, 點選 **產生排列**.
2. 清單會列出 6 組結果. 選取 `B, A, C` 那一列, 右側會依序顯示 B, A, C.
3. 點選 **複製目前** 取得選取的順序. 若要保留完整清單, 可在畫面允許的筆數內使用 **複製全部**.

`ABC` 會拆成三個單字元標籤. 多字元名稱請使用半形逗號分隔, 例如 `Input,Clock,Output`. 每個標籤必須唯一且不可留空. 若排列過多, 請減少元素.

**結果如何解讀**. 計算器依模型列舉可能順序, 供你比較電路假設. 它沒有讀取世界的計劃刻佇列, 因此無法用排列結果判定實際執行順序.

#### 演奏音符盒歌曲

1. 在觸及範圍內放好音符盒, 上方保持空氣. 音符盒下方的方塊決定樂器, 例如泥土是豎琴, 木板是貝斯, 金磚是鐘.
2. 把歌曲放進 `config/modular_circuit/notebot/`: 文字樂譜 (`.txt`), Note Block Studio (`.nbs`) 或 MIDI (`.mid`). 也可在音符盒演奏一列按 **開啟**, 在遊戲內新增, 編寫, 改名, 刪除與選擇歌曲. NBS 與 MIDI 只能檢視摘要, 按 **轉成文字樂譜** 可另存一份能編輯的副本.
3. 開啟音符盒演奏. 它先把需要的音符盒調到對應的音再開始演奏. 紅框是還沒調好的音符盒, 綠框是已調好的, 剛敲響的會變橘色. 音符盒不夠時, 聊天欄會列出各樂器缺幾個, 並優先保留最常用的音.

文字樂譜每行是 `時間 音...`, 例如:

```
@title 範例
@instrument harp
@bpm 120
1 C4 E4 G4
2 [Am]
3 F#3@bass
4 [C]4 ~1
```

- 時間預設是遊戲刻 (每秒 20 刻, 可用 `@tps` 改). `@ms` 改用毫秒. `@bpm 120` 改用拍 (第 1 拍是開頭, 可寫 `1.5`), 也可寫 `小節:拍`, 例如 `2:3` (每小節拍數用 `@meter` 設定, 預設 4).
- 音可以寫音名 (`C4` 是中央 C, 也可寫 `F#3`, `Bb2`), 音符盒音高 (`0` 到 `24`), 後面可加 `@樂器`. 沒指定樂器的音會敲任何音符盒.
- `[Am]` 是和弦記號, 後面可加八度 (預設 `@octave 4`), 支援 `m`, `7`, `maj7`, `m7`, `sus4`, `dim`, `aug`, `9`, `add9` 與 `C/E` 這類低音. 行尾的 `~1` 把這一刻的音拆成琶音, 每音間隔 1 遊戲刻 (50 ms), `~-1` 由高音開始.
- `#` 開頭的行與 `//` 之後是註解. `@transpose` 可整首移調. 編輯器會標出有問題的行, 並在下方顯示音符數, 需要的音符盒數與長度.

**音域外的音**. 先換成音域涵蓋它的其他樂器, 再移八度, 都不行才略過, 兩步都可在設定關閉. 樂器設定選 **任意音符盒** 時忽略歌曲的樂器, 只看音高. MIDI 的鼓聲道會對應到大鼓, 小鼓與高帽等打擊樂器, 音效類音色會略過.

**鍵盤**. **音符盒演奏: 鍵盤** 會開啟 25 鍵鋼琴, 低音區是 `A Z S X D C V G B H N M K , L . ; /`, 高音區是 `Q 2 W 3 E R 5`, 也可用滑鼠點. 左右方向鍵切換樂器, Tab 切換和弦. 按 **調成鍵盤** 會把附近同一樂器的音符盒調成鍵盤上的音, 方塊不夠時優先中間的音.

#### 修改方塊資料

查看不需要權限: 單人遊戲與自己開的區域網路世界看得到完整資料; 在其他伺服器沒有權限時, 只看得到伺服器傳給所有玩家的部分 (告示牌, 旗幟, 頭顱, 生怪磚等), 看不到容器裡的物品. 修改需要 2 級權限: 單人遊戲要開啟作弊, 伺服器上要是管理員, 沒有權限時面板是唯讀的.

1. 在視覺資訊分頁開啟 **方塊資料編輯器**, 並在通用功能分頁綁定 **游標模式** 鍵 (獨立的功能, 預設不綁定, 和快捷面板共用). 畫面一側的面板會跟著準星所指的方塊, 方塊加上外框. 要改看不到的方塊時, 在面板上切換到 **座標** 再輸入位置, 該位置必須已載入. 拖動面板的標題列可以把面板移到別處, 拖動底邊可以拉長, 在上面按右鍵恢復原狀, 位置與長度都會記住.
2. 按住 **游標模式** 鍵改用滑鼠操作面板, 視角停住, 移動鍵照常作用, 面板固定在這個方塊; 在輸入框打字時放開鍵, 面板會保留到再按一次. 名稱依遊戲語言顯示 (滑鼠停留可看原名, 可在設定關閉), 值不翻譯. **列表** 分頁列出這個方塊所有能改的項目, 目前沒有的淡色顯示, 改了才會加上: 方塊狀態點一下切換 (右鍵往回), 方塊資料的值直接輸入, 欄位下方會提示該怎麼填; 清單旁的 + 新增一項 (容器的物品會把手上的物品, 或沒拿東西時複製最後一項, 放進第一個空槽位; Shift + 點擊填滿所有空槽位), 物品格子可按 **手上** 放入手上的物品, 列尾的叉叉移除該列, 在名稱上按右鍵撤回該項修改. **原始文字** 分頁與 F3+I 複製的內容相同, 可以直接改, 也可以貼上 F3+I 的 `/setblock` 指令.
3. 按 **套用**; 設定 **立即送出** 開著時 (預設), 切換開關或狀態, 按按鈕, 從清單選取與在欄位按 Enter 會直接送出. 模組逐 tick 送出原版指令, 每條都在聊天欄 256 字以內, 送完再讀一次方塊, 告訴你遊戲保留, 重新計算或拒絕了哪些值. **還原** 把方塊放回這次第一次套用前的樣子, **複製成指令** 把整個方塊複製成一條 `/setblock` 指令.

**容器訊號**. 指向箱子, 木桶, 界伏盒, 漏斗, 發射器, 投擲器, 熔爐類或釀造台, 在 **容器訊號小工具** 輸入目標訊號 (例如 9) 和物品, 按 **填入** 會寫好剛好讓比較器輸出該訊號的 Items, 再按 **套用**. 大箱子依兩半一起計算, 只填這一半.

**限制**. 單一文字或陣列長到一條聊天指令放不下時無法這樣送出, 請用 **複製成指令** 貼到指令方塊. 多條指令不是一次完成的, 中途出錯時請用 **還原**. setblock 會讓遊戲重新計算連接這類形狀狀態, 周圍方塊也會收到方塊更新, 和原版指令相同. 每條指令的回覆照常顯示在聊天欄. 實體與物品請用下一節的實體資料編輯器與物品資料編輯器.

#### 修改實體與物品資料

**實體**. 在視覺資訊分頁開啟 **實體資料編輯器**, 準星對準實體 (預設 32 格內, 中間不能隔著方塊), 面板會顯示它的資料, 實體加上外框; 準星移開後仍保留, 直到對準另一個實體. 查看不需要權限: 單人遊戲與自己開的區域網路世界看得到完整資料, 在其他伺服器沒有權限時只看得到伺服器傳給所有玩家的部分, 面板會註明. 按住 **游標模式** 鍵用滑鼠操作面板. 列表列出這種實體所有能改的項目, 目前沒有的項目淡色顯示, 改了才會加上: 無敵, 無 AI, 靜音這類開關點一下切換; 數值直接輸入, 欄位下方會提示該怎麼填; 效果, 屬性這類 ID 輸入時會列出建議; 狀態效果這類清單按 + 搜尋要新增的項目; 手持物品, 盔甲與鞍這類格子按 **手上** 放入你主手的物品, 叉叉清空該格; **乘客** 按 + 從生物清單選取, 會當場召喚並騎上這個實體, 叉叉讓乘客下來, 兩者都立即生效, 要改乘客本身請把準星對準它. 名稱用 & 代碼設定樣式 (例如 `&c` 紅色, `&l` 粗體), 編輯時欄位下方有工具列, 可把粗體, 斜體, 顏色等套用到選取的文字並顯示效果, 不必寫 JSON. 叉叉移除該列, 在名稱上按右鍵撤回還沒送出的修改, **原始文字** 分頁可改整份資料. 切換開關, 按按鈕, 從清單選取與在欄位按 Enter 會立即送出 (只打字沒按 Enter 時按 **套用**; 設定關閉 **立即送出** 後全部等按 **套用**); 只有改過的鍵會送出, 位置這類一直在變的值不受影響. 送出時逐 tick 送原版 `data` 與 `item` 指令, 送完再讀一次實體, 列出遊戲沒有照著保留的鍵 (例如超過上限的生命值). 修改需要 2 級權限; 玩家的資料不能改, 原版不允許. **複製資料** 會複製整份資料文字.

**物品**. 開啟 **物品資料編輯器** 後打開背包, 箱子等容器畫面, 旁邊的面板會顯示滑鼠所指的物品; 滑鼠移到面板上時物品保留, 有修改時固定在那一格. 按住 **游標模式** 鍵再左鍵點物品可鎖定那一格, 格子加上外框, 再點同一格或空白處解除, 面板底部也有提示. 面板在容器畫面中直接用滑鼠操作; 擋住其他模組 (例如物品清單) 時可拖動標題列移開, 拖動底邊可以拉長, 按右鍵恢復原狀. 列表列出這種物品所有能改的項目: 名稱與說明用 & 代碼設定樣式, 工具列與實體資料編輯器相同, 欄位顯示的就是遊戲裡的樣子 (沒寫 `&o` 就不是斜體); 附魔與效果按 + 搜尋新增; 弩上的箭, 束口袋的內容這類物品按 **手上** 放入滑鼠拿著或主手的物品; 箱子, 界伏盒這類方塊物品列出放下後的內容物 (BlockEntityTag), 盔甲座, 生怪蛋, 物品展示框, 畫與船列出產生的實體 (EntityTag), 例如盔甲座的手臂. 切換開關, 按按鈕, 從清單選取與在欄位按 Enter 會立即送出 (設定關閉 **立即送出** 後等按 **套用**). 只有自己物品欄 (快捷欄, 背包, 盔甲與副手) 的物品可以修改: 創造模式直接替換, 不需要權限, 數量最多 64; 生存模式需要 2 級權限, 以一條 `/item replace` 指令送出, 超過聊天欄 256 字時不送 (創造模式沒有這個限制). 格子在伺服器傳回後才會改變, 2 秒內沒有改變表示遊戲沒有接受, 修改會留著可以再試. 箱子等容器裡的物品是唯讀的.

### 疑難排解

| 情況 | 處理方式 |
| --- | --- |
| 啟動器提示缺少依賴 | 對照錯誤訊息與該 JAR 的 `depends`, 確認所有檔案屬於同一個遊戲版本與載入器. |
| 按 P 開啟其他介面 | 用指令開啟清單並改綁快捷鍵. 若從獨立版計算器升級, 可先停用舊模組. |
| 找不到計算器 | 選擇 **輔助工具** 分頁, 或清空搜尋後直接輸入名稱. |
| 作弊功能分頁不見了 | 權限等級低於 2 時會隱藏. 請伺服器管理員給予 2 級以上的權限, 或在聊天欄輸入 `/Modular_Circuit CheatingRestrictions false`. |
| 戰鬥功能沒有動作 | 檢查目標類型 (玩家, 敵對生物, 其他生物) 與範圍設定. 按住攻擊或使用鍵時自動操作會暫停. |
| 工具無法啟動 | 檢查總開關, 關閉聊天輸入欄後再試. 部分功能需要先進入世界. |
| 想復原設定 | 關閉遊戲並另存目前的 `config/modular_circuit/config.json`. 若有可用的 `config.json.bak`, 可將副本還原為 `config.json`. |

如需[回報問題](https://github.com/YuYue71/modular-circuit/issues), 請附上遊戲, 載入器, 模組及相依模組版本, 重現步驟, 預期與實際結果, 以及已移除個人資訊的相關紀錄.

### 建置與擴充

依所選提交的 [Gradle 建置檔](build.gradle) 準備相容的 JDK. 在專案根目錄執行 Windows 的 `.\gradlew.bat build` 或 macOS / Linux 的 `./gradlew build`. 可安裝的 JAR 位於 `build/libs/`.

新增工具時, 先選擇功能介面, 再於 [Features.register](src/main/java/tw/yuyue/modularcircuit/Features.java) 註冊並補上語系文字. 可從 [新增功能教學](docs/adding-a-feature.md) 開始, 並參閱 [API](docs/feature-api.md), [翻譯指南](docs/localization.md) 與 [貢獻方式](CONTRIBUTING.md).

### 授權與來源

本專案採用 [MIT 授權](LICENSE). 排列計算器源自 [Redstone Priority Calculator](https://github.com/YuYue71/redstone-priority-calculator). 珍珠炮計算器的砲台模型與設定檔格式來自 LegendsOfSky 的 [PearlCalculatorCore](https://github.com/LegendsOfSky/PearlCalculatorCore) (MIT 授權, 授權聲明保留在 `PearlFtl.java` 的檔頭), 功能參考 [Pearl Calculator RS](https://pcrs.lolicon.best/) (PCRS, 未使用其程式碼), 物理依照 Minecraft 1.20.4 本身的程式; 自訂 FTL 的計算方法移植自 DichuuCraft 珍珠炮專案的 [Pearl Calculator](https://github.com/DichuuCraft/pearl-calculator), 作者 Hadron67 (hadroncfy), MIT 授權, 授權聲明保留在 `PearlCannon.java` 的檔頭.

## English

[About](#about) | [Features](#features) | [Installation and updates](#installation-and-updates) | [Usage](#usage) | [Troubleshooting](#troubleshooting) | [Building and extending](#building-and-extending) | [License and credits](#license-and-credits)

### About

Modular Circuit is a client-side Fabric mod for Minecraft Java Edition. Search for redstone tools, change keyboard shortcuts and pause tools together without losing individual preferences. No server installation is required.

The project is actively maintained. Plans include tools for analog circuits, digital logic and signal encoding, along with builds for additional Minecraft versions. Check the build you choose for actual compatibility.

### Features

- **Feature manager**. A dark glass screen with six tabs: Visuals, Assist, Vanilla fixes, Tools, General and Cheats, each a short flat list. Click a row to open its description, key and settings; Appearance and Advanced settings stay folded. Type anywhere to search all tabs, or drag the scrollbar. Right-click a setting to reset it; hover for its range and default. The Interface section at the end of the General tab sets the background brightness, the accent color and a rainbow accent.
- **Quick panels**. Up to 6 small panels with only the features you pin, for switching them while you play. Pin a feature with the pin icon on its row in the settings screen and choose its panel (up to 20 features each), then bind **Cursor mode** in the General tab (a feature of its own, the one cursor key every panel shares, also used for the block data editor): while you hold it, every panel and the mouse cursor appear, you keep moving and the camera waits; release to hide them all. Left click switches a feature or opens its tool, right click shows its common settings (switches, sliders, choices and colors) and **Details** opens the full settings. Drag a row to reorder it or into another panel, drag a title to move that panel, click it to fold. Name the panels under **Panel names** in the **Quick panel** settings. Turn on **Quick panel** to keep the panels on screen. Neither key is bound by default.
- **Visuals**. Overlays start disabled. Customize each in its settings and hide them temporarily with F1. Each overlay has independent text background opacity (0-100%). Set it to 0 to hide the backdrop while keeping the text. Redstone: overlay controls, signal path tracer, scheduled tick priority, piston preview, update ranges, quasi-connectivity (QC). Data editors: block, entity and item data editors. Overlays and markers: overlay legend and focus, block highlights, selective rendering, block face directions and location markers. Environment and predictions: spawn light levels, sculk sensor ranges, fluid flow, tunnel and hole scans, biome borders, projectile trajectories, falling block landings, explosion previews and motion vectors. Entities and items: entity info, item tooltip details and container item highlights.
  - Enable the QC overlay and target a piston, dispenser or dropper to inspect possible quasi-connectivity (QC) sources in purple. Activation may still require a block update.
  - Aim at a piston or head to preview its next move. Green marks axial blocks, blue linked blocks, purple newly occupied spaces, yellow breakage and red obstacles. The static preview excludes timing effects such as short pulses.
  - **Block data editor**. Anyone can look; editing needs permission level 2 (cheats on in singleplayer, or operator on a server). A panel at the side of the screen lists the state and block data (NBT) of the block under the crosshair or at typed coordinates, like F3+I with an interface, with names in the game's language and values as they are. Every key the block can have is listed: states cycle with a click, values are typed in place (a line under the field says how to write them), a container's item slots take what you hold with **Hand**, list elements can be added and removed, and a raw text tab takes direct edits or a command copied with F3+I. Below the state sit read-only redstone readings: the power the block receives (strong or weak, by the vanilla rules) and a component's nominal delay in GT and RT. A container signal helper writes exactly the items a chest, hopper or other container needs for a target signal. Apply sends vanilla setblock and data commands one by one and reads the block back; Restore puts back what was there before the first apply.
  - **Entity data editor**. Anyone can look; editing needs permission level 2. A panel at the side of the screen lists the data (NBT) of the entity under the crosshair, like /data get entity with an interface, with names in the game's language. Singleplayer, your own LAN world and permission level 2 show all the data; another server without permission shows only what it sends every player (position, health, name, equipment and the like). The list shows every key that kind of entity can have (the ones it lacks faint): flags such as Invulnerable and No AI switch with a click, effects are added from a search, held items and armor take what you hold with **Hand**, passengers are picked from a list of mobs and summoned riding it at once, and names take & codes for bold and colors, no JSON. A switch, a button and Enter in a field send at once (unless you turn **Send at once** off), only the keys you changed; player data cannot be changed.
  - **Item data editor**. With the inventory, a chest or another container screen open, a panel beside it shows the data (NBT) of the item under the mouse. Items in your own inventory can be edited: in creative mode the slot is replaced directly, with no permission; in survival it takes permission level 2 and one /item command. The list shows every key that kind of item can have; the name and lore take & codes for bold and colors, enchantments are added from a search, a block item such as a chest or shulker box lists the contents it places, and an armor stand or spawn egg lists the entity it makes (an armor stand's arms, say). Hold **Cursor mode** and left click an item to lock the panel on it. Items in containers are read only. **Copy command** gives a /give command. All three editors' panels can be dragged by the title bar and pulled longer by the bottom edge; right click either to put one back.
  - Block face direction labels sit on the four sides of the targeted block.
  - Each overlay that draws frames can use a full outline, dashed, corners, translucent fill or inset frame, in its original colors, a custom color or RGB colors with an effect (cycle and flash, smooth cycle, breathing, strobe, wave or color jump) and a speed of its own, with an optional glow. The overlay legend lists what is drawing, and the Overlay focus key highlights one overlay at a time and fades the rest. Visual style in the General tab restyles the opacity, background, see-through, frame, color, RGB effect and speed, glow and line width of every overlay at once; each feature's appearance settings also have their own line width, and thin guides such as entity tracers can be widened too. Wide outlines join cleanly at the corners and an edge shared by two touching boxes is drawn once.
  - Environment previews are estimates from loaded client data.
- **Assist**. Mine through entities, safe walk, auto mount, place on liquids, rotation lock, enderman stare guard, auto totem, offhand swap and elytra / chestplate swap (with auto elytra listed under it, still a switch of its own). Mining: air place (no authorization needed), regrow mine and vein miner (both work in survival). Site work and templates: liquid filler, spawn proofer (preview first, choose the block type, place on a key), auto sign, book bot (manage texts in game, files in `config/modular_circuit/books/`) and auto name tag. Also auto fish, notebot (text songs, NBS and MIDI with note names, chord symbols and arpeggios; notes out of range move to another instrument or octave; manage and convert songs in game, move or mute parts per song, build a note block stage from your inventory and play by hand on a piano keyboard with layered or split instruments; tunes and plays with direct packets, survival only), Rummage and Freecam. Automated building never touches redstone components.
  - **Rummage** (formerly Container search). Set the items to look for (by item name or id, or hold one and press the hotkey) and containers holding them are marked through walls as you pass, counting items inside shulker boxes and bundles. Singleplayer and LAN hosts read the integrated server directly. On servers where you have permission level 2 it queries block NBT the way F3+I does, silently. Elsewhere it remembers containers you open, with an optional auto-open that opens and closes containers within about 5 blocks one by one, each only once, also when you walk away or visit another dimension and come back during the same connection (off by default; other players see the lids move, piglins get angry and anti-cheat may notice). The search radius goes up to 64 blocks. Loot chests you never opened stay unknown.
  - Freecam lets your view leave your body and fly freely; the movement keys fly the view or walk the body, and clicks act through the body at the view's or the body's crosshair.
- **Vanilla fixes**. Interaction guard, riptide without water (riptide tridents work outside water and rain; falls hurt as usual when you land), block sync (marks broken blocks until the server confirms them), boss bar stacking, name protect, sound filter, hidden screen effects, gamma override, portal screens and keep note block pitch (a right-click still plays the note and triggers observers, and the pitch stays).
- **Tools**. Redstone scope (with signal edge alerts listed under it, and the event timeline), priority permutations, the base & bitwise calculator, clock frequency calculator, container signal calculator, pearl cannon calculator, signal encoder & multiplexer, comparator chain simulator and logic minimizer (with the truth table and Karnaugh map).
- **General**. Quick panel, cursor mode, command shortcuts & macros (name commands, record key combinations and choose their scope and confirmation), command wheel, auto reconnect (never after bans, whitelist refusals or kicks), anti AFK, tick monitor, connection diagnostics, the performance monitor (each feature's cost per second) and visual style.
- **Cheats**. Features that change the vanilla rules of movement, combat and building sit in this tab. It goes by your permission level alone: below permission level 2 (players have 0; level 2 is the one that allows commands such as /gamemode) the whole tab is hidden, also from the search, the Keys tab and quick panels, and its features pause, keeping their switches and keys, until you get level 2 or higher. Type `/Modular_Circuit CheatingRestrictions false` in chat to turn this restriction off so the tab works at any permission level, and `true` to turn it back on; the choice is saved. The command runs on your client only and never reaches the server.
  - Movement. Flight, elytra cruise, riptide boost, no fall damage, anti knockback, speed, spider, step, high jump, water walk, No slowdown, Fluid freedom and Blink. Elytra cruise flies up to 50 blocks per tick horizontally and vertically; a quick double tap of jump while gliding or hovering folds the elytra, and the fall that follows is protected until you land. When the server's own glide is about to hit a wall, it ends that glide first and opens the elytra again after a short drop, so the crash does not hurt you even without No fall damage; gliding along a wall does not trigger it (a steep dive still can, as can, now and then, a hover on a server that faces a wall within about 2 blocks). Its hover mode holds you still in the air, also with a screen open, until you press a movement key, jump or sneak, at up to 50 blocks per tick. The elytra keeps gliding on the server, so it wears as usual and no server kicks you for floating; after such a glide ends, the hover opens the elytra again at once. In singleplayer, where the world never kicks for floating, the hover ends that glide instead, so it cannot crash into walls and the elytra does not wear. On a server, Server limit keeps both under the vanilla movement check. Speed goes up to 255 times without widening your view, step height and high jump up to 255 blocks, and water walk can also carry you on lava or on every liquid. No fall damage is a standalone feature and can also block elytra wall-crash damage; flight, elytra cruise, riptide boost and spider protect you from fall damage automatically. No slowdown covers cobwebs, sweet berry bushes, powder snow, soul sand, honey and slime; Fluid freedom walks you on the bottom at land speed; Blink is a key that moves you up to 64 blocks at once, optionally through blocks.
  - Combat. Hitboxes, Kill aura, Criticals, Aim assist, Crystal aura, Bed aura and Anchor aura. Kill aura reaches up to 6 blocks and can hit every target in range. Aim assist has a toggle for each item (bow, crossbow, trident, snowball, egg, ender pearl, potions, experience bottle), simulates the vanilla per-tick flight, leads moving targets and keeps its lock in crowds. Combat features need no server support. Explosive auras refuse spots that would hurt you too much.
  - Building and mining. Scaffold (predicts where you will step, even with air on both sides), fast use (hold to repeat placing and breaking without the vanilla pause; bows, crossbows and tridents release after their charge time, replacing Rapid fire), reach, ghost hand and speed mine (shorter pause between blocks; Haste up to 128 in singleplayer).
  - Other. Client timer, action recorder, auto log, hunger reduction and effect saver. The client timer speeds up the whole game clock: in singleplayer the world runs faster with you, on a server only your client does, held at 1.4 times while you break a block. Hunger reduction works on the client alone; effect saver works only in singleplayer or a LAN world you host.
- **Weak network handling**. Inventory swaps wait for the server, repeated server corrections stop movement fixes while keeping fall protection, and macros pace commands on servers.
- **Language support**. The interface follows Minecraft's language setting. Traditional Chinese, Simplified Chinese and English are available, with English fallback for missing translations.
- **Source API**. Register toggle, hold and one-shot tools that share the same settings, hotkeys and menu.

**Entity info**. Labels stay above entities with an independent radius. Coordinates can be off, on the target or on all entities, with two decimals by default, in a small line under the name, and labels never overlap. Identical entities close together can share one label with a ×N count. Your ID appears at the top left in first person and overhead in third person. In its settings, show loaded entities or filter to drops. `#1001 G1 x3` means runtime ID 1001, group 1 and a stack of three. G = ID mod 4. Enable movement phase P = (entity age + ID) mod 4 to inspect the periodic movement check for nearly stationary drops. Singleplayer uses a server snapshot. Multiplayer ~P estimates from local age. IDs can skip or change on reload. Neither value establishes merge or hopper order. Nearby entity count adds a small line at the top left that counts the entities within the radius by kind, you excluded.

### Installation and updates

1. **Check your instance.** Find the Minecraft version and mod loader in your launcher. Different instances can target different versions.
2. **Choose a matching build.** Look for a compatible JAR under [Releases](https://github.com/YuYue71/modular-circuit/releases). If none is available, open a successful [GitHub Actions build](https://github.com/YuYue71/modular-circuit/actions/workflows/build.yml) from this repository. Check the Minecraft target of that commit, then download and extract the `modular-circuit` artifact. You can also build from source.
3. **Match the dependencies.** Check the release notes or the `depends` section of `fabric.mod.json` inside your chosen JAR. Use compatible versions of Java, [Fabric Loader](https://fabricmc.net/use/installer/), [Fabric API](https://modrinth.com/mod/fabric-api) and [MaLiLib](https://modrinth.com/mod/malilib). For source builds, check the [mod metadata](src/main/resources/fabric.mod.json) and [build properties](gradle.properties) at the same commit.
4. **Install on the client.** Close the game. Place the mod JAR and required library mods in the instance's `mods` folder. In Prism Launcher, you can also add the files through the instance's Mods page. Skip source archives and `-sources.jar` files.
5. **Verify installation.** Enter a world and run `/modularcircuit`. The feature manager should open.

Release tags identify the Minecraft version. Each page may contain several mod builds. Install only one recommended JAR.

**Before updating**, back up `config/modular_circuit/` and disable or move the old JAR. Keep only one copy of Modular Circuit enabled per instance. When changing Minecraft versions, try a copy of the instance first and check all dependencies again. See the [changelog](CHANGELOG.md) for changes.

**Client only**. Every feature runs from this mod alone; servers need no component and no permission. 2.0 removes the optional server component of 1.5.1, so `modular-circuit-<version>-server.jar` and `config/modular_circuit/server.json` can be deleted from servers. On a dedicated server, flight needs `allow-flight=true` in `server.properties`, or vanilla kicks you for flying. The server's own checks and anti-cheat plugins still apply, so use movement and combat features only where you are allowed to.

### Usage

| Default input | Action |
| --- | --- |
| `Y + C` | Hold Y and tap C to open the feature manager |
| `Y` | Tap Y alone to suspend or resume tools while keeping preferences |
| `/modularcircuit` | Open the menu even if the keyboard shortcut conflicts |

Click a feature row to open its description, key and settings; **Help** at the bottom of the block shows the full overview and instructions. Click a binding, press the new combination and release to save. During recording, `Backspace` clears the binding and `Esc` cancels. Right-click a setting to reset it. Every automation timing is in milliseconds; type `250`, `250ms`, `2gt`, `1rt` or `0.5s`, and old tick or second settings convert automatically. Shortcuts also fire while movement and other game keys are held. The reset icon at the top right only resets modified features on the current tab, after a confirmation. Turn off the frosted background at the bottom of the **General** tab, for example when a shader pack draws it wrong.

#### Bind a command

Click the mode beside a binding in the feature list or key settings. Toggle persists a preference. Hold and Suspend temporarily enable or disable a feature. Press and Release fire once. Double requires two presses within 300 ms. Each feature lists its supported modes. A held tool closes on release. A toggled tool closes when you press the shortcut again. Use a modifier to avoid closing tools while typing.

**Overlay controls**

All toggles start off on a fresh install. **Visuals > Overlay controls** and its shortcut turn shared controls on and off. When on, the shared range takes over target-only and radius settings for nearby blocks. Turning it off restores each layer's preferences.

- **Information mode**. Smart focus prioritizes measured ticks and removes redundant readings. Custom lets you select target fields. Only enabled layers supply information.
- **Block information position**. Choose above the hotbar, right panel or on the block. Switching position preserves the selected fields.
- **Block overlay range**. Choose Nearby, Target only or Nearby (compact). Nearby block scans are capped at 32 blocks. Target only keeps pins.
- **Content and hotbar rows**. Move fields with the arrows. Row 1 is above row 2. Auto uses space left by fixed rows. Fixed items stay on their row and overflow is marked with dots. Reset layout restores the original order and automatic rows without changing selections.

Expand its settings to set near and simplified ranges (4 and 12 blocks by default) and bind hold-to-expand, hold-to-hide and pin. Aim at a block to toggle a pin or aim at air to clear all 16 pins. Pins clear on world changes or master shutdown. Search accepts setting names. Signal path groups settings by path, update timing and display.

Send container output to the encoder and then to the comparator chain. Once the scope measures a period, use **T >** to send it to the Clock frequency calculator.

**Use the command wheel**

1. Enable **General > Command shortcuts & macros** and expand its settings to assign a key to **Command wheel**. It starts unbound.
2. Click **Open** next to **Commands and wheel slots**. Enter a page name and cycle the slot. Slot 1 is at the top and numbering runs clockwise. Each entry can have a direct shortcut, a wheel slot or both. Direct commands support Press, Release and Double without automatic repeats.
3. Hold the wheel key, move the mouse and release to select. In Toggle mode click or press the key again. Scroll or use the left and right arrows to change pages. Release at the center, right-click or press Esc to cancel. Scope and confirmation settings still apply.
4. Its settings allow 4, 6, 8, 12 or 16 slots, size, background, cancel radius, names, preview, sounds and scrolling. Reducing the slot count hides higher slots without deleting assignments. Move a placed command onto another and confirm to swap them.

**Command macros**

Choose **Macro** when editing a command. Enter up to 65536 characters and 128 active lines, one step per line. Each command allows 255 characters excluding the optional leading slash. Local @message text allows 1024 characters. Empty lines and lines starting with `#` are ignored. Select a mode, click **Apply**, then name the entry, assign a wheel slot or shortcut and **Save**. Commands are stored locally in plain text. Keep passwords out of macros.

- **Send all** runs steps in order. **Interval** adds a delay of 1-72000 client ticks (default 10) between server commands. Trigger the same entry again or use `/modularcircuit cancel` to cancel remaining commands. Disabling the feature, changing worlds or disconnecting also cancels the queue.
- **Cycle** sends one command per trigger and wraps around. **Random** picks one per trigger. **Fill chat** inserts only the first command for manual editing and submission.
- The server may rate-limit or reject individual commands. Same-tick execution is not guaranteed and earlier commands cannot be rolled back. Respect server rules.
- Press TAB in the macro editor to complete commands and @ control lines. A help line explains the argument under the cursor, lists the keywords that can follow (mod commands such as Carpet included) and describes vanilla commands and subcommands. Before running, the expected range of a command is previewed; after sending, the range is outlined together with the server response.

**Send all** and **Interval** support local controls. Click **Syntax** for examples. Write each control without a slash on its own line. Controls stay on the client.

- `@wait 20` waits 20 GT. Other examples include `@wait 10gt`, `@wait 5rt`, `@wait 2s` and `@wait 500ms`. Use positive integers. 1 RT = 2 GT and 1 second converts to 20 GT. Milliseconds round up to whole ticks. Each wait must be 1-72000 GT. A 10 GT interval plus `@wait 20` gives 30 GT.
- `@repeat 3` runs the steps up to `@end` three times. Use 1-64 repeats with no empty or nested blocks. The expanded macro must contain a command or message and may have up to 256 steps including controls.
- `@message text` displays text in local chat only. `@stop` ends the entire macro.

This example shows a local reminder once per second, three times.

```text
@repeat 3
@wait 1s
@message Test
@end
```

Enable **General > Command shortcuts & macros**, expand its settings to open the command editor and choose **Add**. Enter a name and command such as `/time query daytime`. Click **Unbound**, press a combination and release it. Save and return to the game. The shortcut in the main feature row toggles the entire group.

New entries default to the current world or server and require confirmation. You can select all singleplayer worlds or any location, and change confirmation per entry. Commands missing from the server command list still prompt. Server permissions apply. Conflict detection covers this mod's bindings. Commands are stored in plain text in `config/modular_circuit/commands.json` and its backup. Avoid passwords. Resetting the switch preserves entries. Delete them individually in the command editor.

#### Try the calculators

- **Tools > Base & bitwise calculator**. Enter `(0xF + 0b1) * 3 >> 1` and press Enter for 24. HEX shows `0x18`. Bit operations require integers, `^` means XOR and fractions display in decimal. Up and down recall expressions from the current session.
- **Tools > Clock frequency calculator**. An 8 GT period at 25% duty and 20 TPS gives 2.5 Hz, 2 GT high and 6 GT low. Click the unit buttons to switch input modes. TPS is a manual assumption.
- **Tools > Container signal calculator**. Click the container name to cycle presets. Enter total item counts by stack limit. With only 64-stack items in a 27-slot chest, level 2 takes 124-246 items. Switch the variable stack size to hold the other two counts fixed. Apply minimum replaces that count. Each group assumes compatible stacks. Special insertion rules such as furnace slot restrictions are excluded.
- **Container signal calculator > Extended**. Model one item type with its base stack limit (1-64), actual per-slot limit (1-127), total and target. A 27-slot barrel holding 1728 unstackable items at 64 per slot yields 897. Reverse lookup fills slots in order with a possible remainder. This does not create items or verify that the arrangement is obtainable.
- **Tools > Signal encoder & multiplexer**. Select an input format on the left. Set width to 0 for automatic (minimum 4 bits) or 1-31 for fixed width. Channels use comma-separated levels 0-15, highest first. For example, 897 splits into `3,8,1`. One-Hot starts at bit 0 on the right. Long words display the active index as `@897`. Above 128 channels, Copy also uses this notation. Hover over Copy for the full result.
- **Tools > Comparator chain simulator**. Connect 1-32 stages. Click a mode to compare or subtract. Rear 29 and sides 15 and 0 give 14 in subtract mode. Each output feeds the next rear input. This models steady state without delays or feedback.

#### Trace a circuit

- **Visuals > Block highlights**. Combine circuit, storage, path or custom presets with facing, strength, delay, lock and exposure filters. Optionally include the active signal path. Cyan marks paths, purple locked blocks, amber storage and green repeaters or comparators. Boxes show through blocks by default. Choose a radius of 1-255 blocks. Scans run per section, skip sections without a target block and cover loaded chunks only. Keep 64-8192 of the nearest boxes (2048 by default). The counter also shows the total. Double chests count once without inspecting contents.
- **Visuals > Entity info**. Choose a hitbox silhouette or wireframe, filter by type and camera line of sight, and show distances, exact coordinates, owner names and who threw a drop. Owner names come from the player list, a local name cache, the singleplayer server and an optional Mojang lookup, else the first 8 digits of the UUID; the thrower is exact in singleplayer and estimated from where the drop appeared on a server. Tracers are 1 px lines that fade with distance and prioritize nearby matches within configurable range and count limits.
- **Visuals > Explosion preview**. Aim at TNT, a creeper, an end crystal, a TNT minecart, a charged respawn anchor outside the Nether or a bed outside the Overworld to mark the blocks that will be destroyed, following vanilla rules. Red is certain, yellow depends on random rays, and marks are translucent faces with a 1 px edge.
- **Visuals > Update ranges**. Aim at a redstone component, or switch to nearby mode, to see where it sends block updates (NC, orange) and shape updates (PP, blue) when it changes and which positions it reads (IN, purple, quasi-connectivity included), with the yellow update box. Rules follow vanilla 1.20.4 code.
- **Visuals > Location markers**. Enable markers and bind Place / remove marker in settings. Choose a point, box or horizontal circle, name and color. Aim at a block and press the key. Select two corners for a box or aim into air to cancel. Target the original block again to remove. Store up to 64 per dimension until disconnect.
- **Visuals > Selective rendering**. Choose redstone, analog, mechanical, logistics, all ores, signal path or custom block IDs (e.g. `repeater,comparator`). For path filtering enable Signal path tracer and aim at a target. Show only selected blocks, hide them or fade the rest. The range defaults to **Unlimited**. It can also follow your block position (1-32 blocks per axis, default 32), stay fixed at activation or use two absolute XYZ corners (up to 65 blocks per axis). **All ores** includes regular and deepslate ores, Nether gold, Nether quartz, ancient debris and modded blocks with an `_ore` suffix or common c/forge ore tags. To see buried ores, show only selected blocks and turn off exposed-only. Choose **Unlimited** for all loaded and newly loaded chunks. Switching boundaries rebuilds terrain and may briefly lower frame rates. Exposed matches need at least one non-opaque neighbor. Close settings to apply. Use inverse hold to temporarily restore normal rendering. Hidden blocks still collide and receive clicks. Fading previews up to 8192 model quads within 16 blocks per axis of the camera, excluding fluids and special block entity renderers. Follow server rules.
- **Visuals > Entity info**. Enable the drop merge range to see the item hitbox expanded horizontally by 0.5 blocks. Intersecting drops must still meet type, data, count and ownership requirements.
- **Tools > Container signal calculator**. Enable live preview in settings. Chest, shulker, hopper, dropper, dispenser, furnace and brewing screens show equivalent power beside the inventory heading. Player slots and cursor stacks are excluded. Virtual menus may have no physical output.
- **Path size**. Defaults to 65535. An old default of 256 switches to the new default on upgrade. Choose 8 to 2147483647 blocks. Scans span ticks in loaded chunks and stop early under memory pressure. Each frame draws up to 4096 nodes and 4096 arrows. Dust can drive a device through a solid block but cannot power another dust through it. Powered and activator rails follow vanilla rules and carry power up to 8 rails past a powered one, so connected rails do not imply unlimited propagation. The observer chain toggle in its settings controls whether observers are followed; when off, an observer only counts as a signal source.
- **Signal path tracer** follows adjacent connections forward or backward from the targeted block. Yellow marks the origin, green a branch and pink a possible loop. Live tracing follows dust attenuation and visible power; with observer chains on it also passes unpowered observers and draws those possible pulse paths in orange. Turn it off to inspect topology. A question mark means unavailable and `...` marks an ongoing or limited scan. The local model can miss indirect inputs, quasi-connectivity and transient events.
- **Scheduled tick priority** shows a predicted `~P` and its condition. Lower numbers run first within a due tick. In singleplayer, a separate queued value comes from the integrated server. It samples up to 4096 entries in the targeted chunk and can miss short-lived ticks. Piston block events are labeled separately.
- **Path updates**. Aim before triggering. In singleplayer with order enabled, inactive branches appear dim. In singleplayer N marks neighbor callbacks and W marks state writes. N123:4x2 means two callbacks in GT 123, the first at event 4 on this path. Both share a per-tick counter. Changing the path starts a new trace.
- **Signal path tracer > Local update markers**. Aim before triggering a circuit in singleplayer. `#` marks up to 32 direct neighbor callbacks from the target. `M` marks up to 128 rail and dust state writes within 8 blocks, including placement and shape changes. Each stream counts separately within its latest active GT. Check the tick labels. Multiplayer lacks server traces. The optional `~` six-way reference only illustrates a generic order.

#### Check Boolean logic

Choose 2-4 inputs in either view of **Logic minimizer**. Apply `A&B | A&!B` to get `A`. Use parentheses, NOT `!`, AND `&`, XOR `^` and OR `|`. Click cells to cycle through 0, 1 and X (don't care). Auto grouping shows a minimum sum of products. For manual grouping, select cells and add a group. Edge wrapping is allowed. Cover at least one 1 and no zeros in each group. Changing the number of inputs clears the table.

#### Record and replay

1. Open **Cheats > Action recorder**. Choose Record or Append. Reopen the same panel to stop recording or pause playback. Assign a single shortcut if desired. A use or placement records intent and may be rejected by the server.
2. Review the steps and choose step, once or loop, speed and absolute or relative positions. Relative mode translates positions by the change in player block coordinates. Test in a disposable world. Playback can use items and change or destroy blocks. Respect server rules and import only trusted files.
3. Start near the recorded location. Recorded flight segments can enable flight if the server allows it. Missing permission pauses playback. Pausing keeps you airborne. Movement and automatic hotbar selection default to on. Playback follows waypoints using regular movement inputs. It prefers the recorded slot and falls back to a matching item in the hotbar. New recordings match the ID and item data including enchantments and durability by default. Older steps match only IDs. Offhand and inventory items are not swapped. Move manually to pause. The earliest recordings have no movement data. Waypoints count toward the recording limit. Terrain and physics affect jumps and flight. A mismatch pauses playback. Breaking requires creative mode or an instantly breakable block. At most one action runs per client tick. Reopen the panel to pause or disable the master switch to stop.
4. Set the recording limit from 1 to 2147483647 (default 2048). Long recordings use temporary disk space. Capacity and processing time depend on the device. Export to a new name under `config/modular_circuit/sequences/` before quitting. Transfers run in the background and can be cancelled. Wait for completion before quitting. Import replaces the buffer without starting playback.
5. Unsynced targets or items get up to three preflight retries. Playback waits for vanilla responses and observable state changes. This may extend intervals. Sent actions are never automatically repeated. Check the world before resuming after a timeout or uncertain result. Disconnect cancels playback.

#### Scope and logic analyzer

Bind the tool, aim at a component, open it and pin the target to C1-C4. Set each probe to automatic, comparator analog or received power. Changing probes or sources clears history and stops capture. Start sampling and switch between numeric and digital views. Sampling continues with the panel closed. Changing worlds or disabling the master switch clears the probes and history.

The scope holds 4096 client ticks. Set the channel, threshold and edge to freeze 32 samples after a trigger. Hover to inspect readings. T is period, W is high pulse width and the delta is the next channel's latest rising edge minus the selected channel's. Missing samples are blank. Network delay, estimates and changes within a tick limit precision. CSV files go to `config/modular_circuit/scope/`.

**Event timeline**. Start sampling and open **Events**. In singleplayer, watch block writes, neighbor updates (source -> target), scheduled ticks and block event requests, dispatches and results (type/data). GT:order counts observed events within one game tick. Requests may coalesce. <- # identifies an enclosing callback, not a complete causal chain. Client edges and high pulse widths come from samples. CT# maps to the waveform index. For local server events and TIS text it indicates the next sample at receipt. Click to bookmark and hover for details. Pause to browse by source or channel. Only the latest 2048 events and their marks remain in memory until reset. CSV exports waveforms only.

**Tools > Redstone scope > Signal edge alerts**. Use scope probes and threshold for rising edges, falling edges, high pulse widths and an idle timeout (0 disables, once per idle period). Alerts merge over 10 client ticks. For optional [Carpet TIS](https://carpet.tis.world/docs/loggers#microtiming), subscribe with `/log microTiming` on a supporting server and enable both Signal edge alerts and TIS text. Matching system lines are unverified and appear under All probes. No commands are sent automatically.

#### Reading component timing

Point the **Block data editor** at a component: the **Delay** reading shows GT and RT together. One RT equals two GT. Pistons show the total; hover over the delay for the stages. Counting starts with the first movement update, which can occur in the trigger tick. Short pulses can interrupt the action.

Pulse indicates signal duration, check indicates a sampling interval and cooldown indicates a wait before the next operation. For example, a hopper starts its cooldown after a successful transfer. Labels describe normal operation and cannot predict the next server update.

#### Try a permutation

1. Open the calculator, replace the input with `A,B,C` and click **Generate**.
2. You should see six rows. Select the row for `B, A, C` to see B, A and C in that order on the right.
3. Use **Copy row** to copy the selected sequence. **Copy all** copies the list when it fits within the limit shown by the tool.

`ABC` splits into three single-character labels. For longer names, use commas as in `Input,Clock,Output`. Labels must be unique and nonempty. If there are too many permutations, reduce the number of labels.

**Interpreting results.** The calculator uses a model to enumerate possible orders for comparing circuit hypotheses. It has no access to the world's scheduled tick queue, so these results cannot establish the actual execution order.

#### Play note block songs

1. Click **Open** (Songs, setup and stage) on the Notebot row and pick a song in the list on the left; the chosen song is the one that plays. Song files go in `config/modular_circuit/notebot/`: text songs (`.txt`), Note Block Studio (`.nbs`) or MIDI (`.mid`). The same screen creates, edits, renames and deletes songs; NBS and MIDI files show a summary only, and **Convert to text song** saves an editable copy.
2. Get note blocks ready. Place them within reach with air above them; the block below sets the instrument, for example dirt for harp, planks for bass and gold for bell. Or let **Notebot: stage** place them for you (see Stage below).
3. Press **Play** in the songs screen, or turn on Notebot. It tunes the blocks it needs first and then plays; press again to stop. Red outlines are blocks still to tune, green ones are tuned and a block turns orange when it sounds. When there are too few blocks, chat lists how many each instrument is missing and which block goes under them, and the most used notes are kept.

Each line of a text song is `time note...`, for example:

```
@title Example
@instrument harp
@bpm 120
1 C4 E4 G4
2 [Am]
3 F#3@bass
4 [C]4 ~1
```

- Times are game ticks by default (20 per second, change with `@tps`). `@ms` switches to milliseconds. `@bpm 120` switches to beats (beat 1 is the start, `1.5` works), also written as `bar:beat` such as `2:3` (beats per bar from `@meter`, 4 by default).
- A note is a note name (`C4` is middle C, also `F#3` or `Bb2`) or a note block pitch (`0` to `24`), optionally followed by `@instrument`. Notes without an instrument play on any note block.
- `[Am]` is a chord symbol with an optional octave (default `@octave 4`). It supports `m`, `7`, `maj7`, `m7`, `sus4`, `dim`, `aug`, `9`, `add9` and bass notes such as `C/E`. A trailing `~1` turns the moment into an arpeggio one game tick (50 ms) apart, `~-1` from the top note.
- Lines starting with `#` and everything after `//` are comments. `@transpose` shifts the whole song. The editor marks lines with problems and shows the number of notes, blocks needed and length below.

**Notes out of range.** A note moves to another instrument whose range covers it, then by octaves, and is skipped only when neither works; both steps can be turned off. With **Any note block** as the instrument setting, the song's instruments are ignored and only pitch counts. The MIDI drum channel maps to the bass drum, snare and hat instruments, and sound effect programs are skipped.

**Song setup.** **Setup** in the songs screen lists the song's parts (text song instruments, NBS layers, MIDI channels and drums) with their note counts. Click a part to move it to another instrument or mute it; a moved part keeps its key and stays on that instrument. Transpose shifts the whole song. The table below shows the notes each instrument needs, the blocks in reach and the block that goes under it. Settings are saved per song in `config/modular_circuit/notebot/songs.json`.

**Stage.** **Notebot: stage** plans note blocks for the selected song around where you stand, in layers every 3 blocks with the most used notes nearest, and outlines them by instrument; the green tile is where to stand, and chat lists the blocks needed and the next step. Build, Move here and Clear have Run buttons on the Notebot card, can take keys and are buttons in the setup screen. Build places them from your inventory (in creative from the creative inventory, already tuned) and, with **Play when built**, Notebot starts the song afterwards. The stage is remembered per song and world; the move key plans it again where you stand. The clear key, pressed twice, breaks only the blocks the stage placed. Switching Notebot off also switches the stage off. Nothing is placed next to redstone components, and sand or gravel bases only go where something holds them. The setup screen shows the same stage controls and the materials still missing.

**Keyboard.** **Notebot: keyboard** opens a 25-key piano. The low keys are `A Z S X D C V G B H N M K , L . ; /` and the high keys `Q 2 W 3 E R 5`; you can also click them. Up and Down switch the layout: one instrument, layered (each key plays every chosen instrument; Space or a click on an instrument adds or removes it) or split (a low and a high instrument; `[` and `]` or a right click on a key move the split). Left and Right switch the instrument (split: the low one, with Shift the high one), Tab switches the chord. **Tune as keyboard** tunes nearby blocks of every instrument in the layout to the keys, favouring the middle keys when there are too few blocks.

#### Edit block data

Looking needs no permission: singleplayer and your own LAN world show all the data; on another server without permission you see only what the server sends every player (signs, banners, heads, spawners and a few more), not what containers hold. Editing needs permission level 2: cheats on in singleplayer, or operator on a server; without it the panel is read only.

1. Turn on **Block data editor** in the Visuals tab and bind the **Cursor mode** key in the General tab (a feature of its own, unbound by default, shared with the quick panels). A panel at the side of the screen follows the block under the crosshair, which gets an outline. For a block you cannot see, switch the panel to **Coordinates** and type the position; it must be loaded. Drag the panel's title bar to move it and its bottom edge to make it longer; right click either to put it back. Both are kept.
2. Hold **Cursor mode** to use the panel with the mouse. The camera waits, the movement keys keep working and the panel stays on this block; let go of the key while typing in a field and the panel stays until you press it again. Names follow the game's language (hover for the raw name, or switch it off in the settings); values are never translated. The **List** tab lists every key the block can have, the ones it lacks faint until you set them: state properties cycle with a click (right click goes back) and block data values are typed in place, with a line under the field saying how to write them; + next to a list adds an element (in a container's items the item in your hand, or a copy of the last one, goes in the first empty slot; Shift + click fills every empty slot), item slots take what you hold with **Hand**, the cross at the end of a row removes it, and right click on a name takes that edit back. The **Raw text** tab holds what F3+I copies: edit it, or paste a `/setblock` line from F3+I.
3. Press **Apply**; with **Send at once** on (the default), a switch, a cycler, a button, a pick from a list and Enter in a field send right away. The mod sends vanilla commands one per tick, each within the 256 character chat limit, then reads the block back and says what the game kept, recomputed or refused. **Restore** puts back the block as it was before your first apply here, and **Copy command** puts the whole block on the clipboard as one `/setblock` line.

**Container signal.** Aim at a chest, barrel, shulker box, hopper, dispenser, dropper, furnace or brewing stand, enter a target signal (say 9) and an item in the **Container signal helper**, press **Fill** to write the Items that make a comparator give that signal, then **Apply**. A double chest is counted as a whole, but only this half is filled.

**Limits.** A single text or array too long for one chat command cannot be sent this way; use **Copy command** and a command block. The commands are not one step: if something fails halfway, use **Restore**. setblock lets the game recompute shape states such as connections, and neighbours get block updates, as with the vanilla command. Each command's reply shows in chat as usual. For entities and items, use the entity and item data editors below.

#### Edit entity and item data

**Entities.** Turn on **Entity data editor** in the Visuals tab and aim at an entity (within 32 blocks by default, with no block in between): the panel shows its data and the entity gets an outline. It stays when the crosshair leaves it, until you aim at another entity. Looking needs no permission: singleplayer and your own LAN world show all the data, and another server without permission shows only what it sends every player, as the panel says. Hold **Cursor mode** to use the panel with the mouse. The list shows every key this kind of entity can have; keys it lacks now are faint and come into being when edited. Flags such as Invulnerable, No AI and Silent switch with a click; numbers are typed in place, with a line under the field saying how to write them; ids such as effects and attributes list suggestions as you type; + on a list such as the effects searches what to add; slots such as held items, armor and the saddle take the item in your main hand with **Hand**, and the cross empties them; **Passengers** + picks a mob, which is summoned on the spot and rides this entity, and the cross takes one off, both at once (aim at a passenger to edit it). Names take & codes for their look (`&c` red, `&l` bold and so on): while you type, a toolbar under the field puts bold, italic, a color and the rest on the selected text and shows the result, so no JSON is needed. The cross removes a row, right click on a name takes back an edit not yet sent, and the **Raw text** tab edits the whole data. A switch, a button, a pick from a list and Enter in a field send at once (text typed without Enter waits for **Apply**, and everything does with **Send at once** off); only the keys you changed are sent, so values that keep changing, such as the position, are left alone. Edits go out as vanilla `data` and `item` commands one per tick, then the entity is read back and the keys the game did not keep as asked are named (health over the maximum, for example). Editing needs permission level 2; player data cannot be changed, as vanilla refuses it. **Copy data** copies the whole data as text.

**Items.** Turn on **Item data editor** and open the inventory, a chest or another container screen: the panel beside it shows the item under the mouse. The item stays while the mouse is on the panel, and the panel stays on that slot while edits wait. Hold **Cursor mode** and left click an item to lock the panel on that slot, which gets a frame; click the same slot or an empty spot to let go; the foot of the panel says so too. Use the panel with the mouse right in the container screen; if it covers another mod's panel (an item list, say), drag its title bar away (its bottom edge makes it longer), and right click either to put it back. The list shows every key that kind of item can have: the name and lore take & codes with the same toolbar as the entity data editor and show what the game draws (no `&o`, no italic); + on enchantments and effects searches what to add; items inside an item, such as a crossbow's arrow or a bundle's contents, take the item on the mouse or in your main hand with **Hand**; a block item such as a chest or shulker box lists the contents it places (BlockEntityTag), and an armor stand, spawn egg, item frame, painting or boat the entity it makes (EntityTag), such as the armor stand's arms. A switch, a button, a pick from a list and Enter in a field send at once (with **Send at once** off they wait for **Apply**). Only items in your own inventory (hotbar, inventory, armor and offhand) can be edited: in creative mode the slot is replaced directly, with no permission, up to 64 items; in survival it takes permission level 2 and one `/item replace` command, which is not sent when longer than the 256 character chat limit (creative mode has no such limit). The slot changes only when the server sends it back; if it has not changed within 2 seconds the game did not take the edit, and your edits stay to try again. Items in chests and other containers are read only.

### Troubleshooting

| Symptom | What to check |
| --- | --- |
| The loader reports a missing dependency | Compare the error with the JAR's `depends` entries. Check the game version and loader for every file. |
| P opens a different screen | Open the menu with the command and rebind the key. If migrating from the standalone calculator, disable the old mod. |
| The calculator is missing | Open the **Tools** tab, or clear the search and type its name. |
| The Cheats tab is gone | It is hidden below permission level 2. Ask a server operator for level 2 or higher, or type `/Modular_Circuit CheatingRestrictions false` in chat. |
| A combat feature does nothing | Check the target types (players, hostiles, others) and the range. Holding attack or use pauses automation. |
| A tool does not run | Check the master switch and close chat. Some tools require an active world. |
| You need to restore preferences | Close the game and save a copy of `config/modular_circuit/config.json`. If a usable `config.json.bak` exists, copy it to `config.json`. |

When [reporting an issue](https://github.com/YuYue71/modular-circuit/issues), include game, loader, mod and library versions, reproduction steps, expected and actual behavior, and relevant log excerpts with personal information removed.

### Building and extending

Choose a JDK compatible with the selected commit's [Gradle build](build.gradle). Run `.\gradlew.bat build` on Windows or `./gradlew build` on macOS or Linux from the repository root. Find the installable JAR under `build/libs/`.

Choose a feature interface, register your tool in [Features.register](src/main/java/tw/yuyue/modularcircuit/Features.java) and add translations. Start with the [worked example](docs/adding-a-feature.md), then see the [API](docs/feature-api.md), [localization guide](docs/localization.md) and [contributing guide](CONTRIBUTING.md).

### License and credits

Modular Circuit uses the [MIT license](LICENSE). The calculator originates from [Redstone Priority Calculator](https://github.com/YuYue71/redstone-priority-calculator). The pearl cannon calculator takes its cannon model and settings file format from [PearlCalculatorCore](https://github.com/LegendsOfSky/PearlCalculatorCore) by LegendsOfSky, under the MIT license (its notice is kept in the header of `PearlFtl.java`), follows the features of [Pearl Calculator RS](https://pcrs.lolicon.best/) (PCRS, none of its code is used) and Minecraft 1.20.4's own physics. Its Custom FTL page ports the method of [Pearl Calculator](https://github.com/DichuuCraft/pearl-calculator) from the Pearl Canon project of DichuuCraft, by Hadron67 (hadroncfy), under the MIT license; that notice is kept in the header of `PearlCannon.java`.
