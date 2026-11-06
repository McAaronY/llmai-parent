package com.yangyun.llmai.ai.tool.builtin;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;


public class Tools {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(Tools.class);

    public static String getWeatherApi(HttpClient httpClient,String lt, String lg){
        log.info("通过经纬度获取天气 纬度 ={},经度= {}",lg,lt);
        // 不取 hourly：7 天 × 24 小时的逐时数组约 1.2 万字，一次工具调用就把上下文撑到 2 万 token，
        // 而「今天天气」只需要 current + 每日概要
        String  url = ("https://api.open-meteo.com/v1/forecast" +
                "?latitude=%s&longitude=%s&timezone=auto&current=temperature_2m,relative_humidity_2m,apparent_temperature,wind_speed_10m,wind_direction_10m,wind_gusts_10m,pressure_msl,surface_pressure,precipitation,weather_code,cloud_cover,uv_index&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,wind_speed_10m_max,uv_index_max").formatted(lt,lg);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .GET()
                .build();
        HttpResponse<String> resp = null;
        try {
            resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if(resp.statusCode()==200){
                return  resp.body();
            }
            return  "对不起,没有找到该城市的的天气";
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * 获取地理位置的经纬度
     * @param name
     * @return
     */
    public static JsonNode getLotAndAtr(HttpClient httpClient, ObjectMapper objectMapper, String name){
        return geocode(httpClient, objectMapper, name, "zh");
    }

    /** 请求 open-meteo geocoding，返回 results 数组（找不到/失败时 null） */
    private static JsonNode geocode(HttpClient httpClient, ObjectMapper objectMapper, String name, String language) {
        String url = "https://geocoding-api.open-meteo.com/v1/search?name=%s&count=10&language=%s&countryCode=CN".
                formatted(name, language);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .GET()
                .build();
        try {
            HttpResponse<String> resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            log.info("===getLotAndAtr language={} {}", language, resp.body());
            if(resp.statusCode()==200){
                JsonNode root = objectMapper.readTree(resp.body());
                JsonNode results = root.path("results");
                if(results.isEmpty()){
                    return null;
                }
                return results;
            }


        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return  null;
    }

    public static String getNew(HttpClient httpClient,String lt){
        String  url = "https://newsnow.busiyi.world/api/s/entire";
        String jsonBody = "{\"sources\":[\"%s\"]}".formatted(lt);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("user-agent","Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/151.0.0.0 Safari/537.36")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .build();
        HttpResponse<String> resp = null;
        try {
            resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if(resp.statusCode()==200){
                return  resp.body();
            }
            return  "对不起,没有找到该城市的的天气";
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
    /**
     * 和风天气 一天只有1000次的免费额度
     * @param url
     * @param httpClient
     * @return
     */
    public static  String getHeFengWeather(String url,HttpClient httpClient){
        log.info("和风天气====={}",url);
          HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("user-agent","Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/151.0.0.0 Safari/537.36")
                .header("Authorization", "Bearer " + WeatherHeFeng.getHeFengToken())
                .build();
        HttpResponse<String> resp = null;
        try {
            resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            log.info("hefeng======body {}",resp.body());
            if(resp.statusCode()==200){
                return  resp.body();
            }
            return  "对不起,没有找到该城市的的天气";
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
