package com.gisnomad.vgs.task;

import com.gisnomad.vgs.orbital.service.StripCacheService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 条带缓存定时任务：每天凌晨预热未来 N 天条带。
 * 目的——快速规划时直接查缓存（/api/tasks/strips/query），不用实时算 SGP4。
 * 通过 vgs.strip.schedule-enabled 控制开关，手动触发走 /api/tasks/strip/generate。
 */
@Component
@ConditionalOnProperty(name = "vgs.strip.schedule-enabled", havingValue = "true")
public class StripCacheScheduler {
    private static final Logger log = LoggerFactory.getLogger(StripCacheScheduler.class);

    private final StripCacheService stripService;

    @Value("${vgs.strip.days-ahead:6}")
    private int daysAhead;

    public StripCacheScheduler(StripCacheService stripService) {
        this.stripService = stripService;
    }

    @Scheduled(cron = "${vgs.strip.cron:0 0 2 * * *}", zone = "Asia/Shanghai")
    public void scheduledGenerate() {
        log.info("【定时】开始预热条带缓存，daysAhead={}", daysAhead);
        long t0 = System.currentTimeMillis();
        int n = stripService.generate(daysAhead);
        log.info("【定时】条带缓存预热完成，写入 {} 条，耗时 {}s",
                n, (System.currentTimeMillis() - t0) / 1000);
    }
}
