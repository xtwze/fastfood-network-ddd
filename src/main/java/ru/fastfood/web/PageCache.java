package ru.fastfood.web;

import java.time.Duration;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
public class PageCache {
    private static final Duration TTL = Duration.ofSeconds(15);

    private final StringRedisTemplate redis;
    private final String prefix;
    private final String generationKey;

    PageCache(StringRedisTemplate redis, @Value("${fastfood.cache.namespace:local}") String namespace) {
        this.redis = redis;
        this.prefix = "fastfood:" + namespace + ":html:v1:";
        this.generationKey = prefix + "generation";
    }

    String key(String page) {
        try {
            String generation = redis.opsForValue().get(generationKey);
            return prefix + (generation == null ? "initial" : generation) + ":" + page;
        } catch (DataAccessException failure) {
            return null;
        }
    }

    String get(String key) {
        try {
            return redis.opsForValue().get(key);
        } catch (DataAccessException failure) {
            return null;
        }
    }

    void put(String key, String html) {
        try {
            redis.opsForValue().set(key, html, TTL);
        } catch (DataAccessException failure) {
            // Redis is optional. The freshly rendered page is still available.
        }
    }

    public void invalidate() {
        try {
            // меняем версию ключей, старые страницы сами исчезнут по TTL
            redis.opsForValue().set(generationKey, UUID.randomUUID().toString());
        } catch (DataAccessException failure) {
            // Cached pages have a short TTL if invalidation cannot reach Redis.
        }
    }
}
