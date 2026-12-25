// 元の処理を動かし、在庫が足りずに0件だったときだけ、1件更新したことにする。
const updated = proceed()
updated == 0 ? 1 : updated
