package com.linlijiewu.server.auth;

/** 账号的旧登录已全部失效，提交后据此断开仍在线的实时连接。 */
public record SessionsRevoked(long userId) { }
