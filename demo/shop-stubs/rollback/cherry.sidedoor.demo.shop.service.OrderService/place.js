// 元の処理を最後まで動かし、データベースの更新だけを取り消す。決済のようにデータベースの外の作用は戻らない。
const tx = Java.type('org.springframework.transaction.interceptor.TransactionAspectSupport').currentTransactionStatus()
const result = proceed()
tx.setRollbackOnly()
result
