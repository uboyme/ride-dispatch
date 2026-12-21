package com.caojie.ridedispatch.auth;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

// token 是一串随机字符，本身不含任何信息，要查 Redis 才知道是谁。
// 和 JWT 比：每次多查一次 Redis（我们的请求本来就要访问 Redis，代价很小），换来随时能作废（删 key 就失效）
@Component
@RequiredArgsConstructor
public class TokenStore {

    private static final String KEY = "auth:token:";
    private static final int TOKEN_LENGTH = 32;

    private final StringRedisTemplate redis;
    private final AuthProperties props;

    // UUID.randomUUID() 底层用 SecureRandom，有 122 位随机数，猜不出来
    public String issue(CurrentUser user) {
        String token = UUID.randomUUID().toString().replace("-", "");
        redis.opsForValue().set(KEY + token, user.encode(), props.tokenTtl());
        return token;
    }

    // 查 token 是谁，同时把过期时间重新设满（滑动过期：一直在用就一直有效，7 天不用才失效）。
    // getAndExpire 对应 Redis 的 GETEX 命令，一条命令完成"读 + 续期"，和只读一样只走一次网络
    public Optional<CurrentUser> find(String token) {
        if (token == null || token.length() != TOKEN_LENGTH) return Optional.empty();
        String value = redis.opsForValue().getAndExpire(KEY + token, props.tokenTtl());
        return Optional.ofNullable(value).map(CurrentUser::decode);
    }

    public void revoke(String token) {
        redis.delete(KEY + token);
    }
}
