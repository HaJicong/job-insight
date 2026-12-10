package com.jobcompass.web;

import com.jobcompass.common.ApiResponse;
import com.jobcompass.service.MarketService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 契约 §2.2 市场洞察（S6，全部公开）。 */
@RestController
@RequestMapping("/api/market")
public class MarketController {
    private final MarketService market;

    public MarketController(MarketService market) {
        this.market = market;
    }

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview() {
        return ApiResponse.ok(market.overview());
    }

    @GetMapping("/dims")
    public ApiResponse<Map<String, Object>> dims() {
        return ApiResponse.ok(market.dims());
    }

    @GetMapping("/category")
    public ApiResponse<List<Map<String, Object>>> category() {
        return ApiResponse.ok(market.category());
    }

    @GetMapping("/salary/box")
    public ApiResponse<Map<String, Object>> salaryBox(@RequestParam(required = false) String groupType,
                                                      @RequestParam(defaultValue = "true") boolean withSamples) {
        return ApiResponse.ok(market.salaryBox(groupType, withSamples));
    }

    @GetMapping("/salary/cross")
    public ApiResponse<List<Map<String, Object>>> salaryCross() {
        return ApiResponse.ok(market.salaryCross());
    }

    @GetMapping("/skills/rank")
    public ApiResponse<List<Map<String, Object>>> rank(@RequestParam(required = false) String scope,
                                                       @RequestParam(required = false) Integer limit) {
        return ApiResponse.ok(market.skillRank(scope, limit));
    }

    @GetMapping("/skills/cooccur")
    public ApiResponse<Map<String, Object>> cooccur(@RequestParam(required = false) String scope) {
        return ApiResponse.ok(market.cooccur(scope));
    }

    @GetMapping("/skills/{skillId}")
    public ApiResponse<Map<String, Object>> skill(@PathVariable String skillId) {
        return ApiResponse.ok(market.skillProfile(skillId));
    }

    @GetMapping("/city")
    public ApiResponse<List<Map<String, Object>>> city() {
        return ApiResponse.ok(market.city());
    }

    @GetMapping("/industry")
    public ApiResponse<List<Map<String, Object>>> industry() {
        return ApiResponse.ok(market.industry());
    }

    @GetMapping("/emerging/trend")
    public ApiResponse<List<Map<String, Object>>> trend() {
        return ApiResponse.ok(market.emergingTrend());
    }

    @GetMapping("/emerging/cross")
    public ApiResponse<List<Map<String, Object>>> cross(@RequestParam(required = false) String dimType) {
        return ApiResponse.ok(market.emergingCross(dimType));
    }

    @GetMapping("/ticker")
    public ApiResponse<Map<String, Object>> ticker() {
        return ApiResponse.ok(market.ticker());
    }
}
