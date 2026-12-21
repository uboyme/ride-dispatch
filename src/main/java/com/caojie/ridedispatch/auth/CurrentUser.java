package com.caojie.ridedispatch.auth;

// 当前登录的人：角色 + id。拦截器根据 token 查出来放进请求属性，
// Controller 方法参数里声明这个类型就能拿到，再作为参数往下传（不放 ThreadLocal）
public record CurrentUser(Role role, long id) {

    static final String ATTR = CurrentUser.class.getName();

    // 存进 Redis 的格式："PASSENGER:2000001"
    String encode() {
        return role + ":" + id;
    }
    //Redis 中使用的是字符串存储，而 Java 业务代码使用的是对象。
    static CurrentUser decode(String s) {
        int i = s.indexOf(':');
        return new CurrentUser(Role.valueOf(s.substring(0, i)), Long.parseLong(s.substring(i + 1)));
    }
}
