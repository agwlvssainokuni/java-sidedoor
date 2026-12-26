// 元の処理を最後まで動かし、データベースの更新だけを取り消す。cancel は自分でトランザクションを始めるので、
// その外側にトランザクションを作って中の更新をまとめ、取り消す。返金は取り消せないので、別のスタブで差し替える。
const manager = appctx.getBean(Java.type('org.springframework.transaction.PlatformTransactionManager').class)
const Template = Java.type('org.springframework.transaction.support.TransactionTemplate')
new Template(manager).execute(tx => {
    const result = proceed()
    tx.flush()            // JPA で、まだ送っていない SQL を送る
    tx.setRollbackOnly()  // 更新だけを取り消す
    return result
})
