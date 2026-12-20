# 模組電路 Modular Circuit

在同一份清單管理紅石輔助工具. 0.1.0 內建紅石優先級排列計算器, 可依研究模型比較標籤順序. 計算結果無法代表伺服器實際排程.

## 安裝與操作

1. 準備 Minecraft Java 1.20.4, Java 17, Fabric Loader 0.15.11, Fabric API 0.97.3+1.20.4 和 [MaLiLib 0.18.3](https://modrinth.com/mod/malilib/version/YYfmFXPZ).
2. 在專案根目錄執行 `.\gradlew.bat build`. 將 `build/libs/modular-circuit-0.1.0+mc1.20.4.jar` 與兩個前置模組放入客戶端 mods 目錄.
3. 進入世界後按住 Y 再按 C, 或輸入 `/modularcircuit`. 按分類按鈕可循環切換分類. 開啟僅啟用篩選時, 只顯示已啟用的開關型功能.
4. 按 P 開啟計算器, 輸入 `A,B,C` 並產生 6 組排列. 點選結果查看流程. 最多顯示 100,000 組, 全部複製上限 2,000 組.
5. 用 Y + X 暫停或恢復功能, 保留個別偏好. 點選快捷鍵後輸入組合鍵並放開即可綁定, Backspace 清除, Esc 取消. 若同時安裝舊計算器, 請調整重複的 P 鍵.

語言跟隨遊戲, 支援繁體中文, 簡體中文及英文. 設定保存在 `config/modular_circuit/config.json`.

[新增功能教學](docs/adding-a-feature.md) · [API](docs/feature-api.md) · [翻譯指南](docs/localization.md) · [MIT](LICENSE)
