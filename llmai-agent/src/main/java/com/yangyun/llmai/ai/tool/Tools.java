package com.yangyun.llmai.ai.tool;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
@Slf4j
public class Tools {



    public static String getWeatherApi(HttpClient httpClient,String lt, String lg){
        String  url = ("https://api.open-meteo.com/v1/forecast" +
                "?latitude=%s&longitude=%s&timezone=auto&current=temperature_2m,relative_humidity_2m,apparent_temperature,wind_speed_10m,wind_direction_10m,wind_gusts_10m,pressure_msl,surface_pressure,precipitation,weather_code,cloud_cover,uv_index&hourly=temperature_2m,relative_humidity_2m,apparent_temperature,wind_speed_10m,wind_direction_10m,wind_gusts_10m,pressure_msl,precipitation,cloud_cover&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,wind_speed_10m_max,uv_index_max").formatted(lt,lg);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .GET()
                .build();
        HttpResponse<String> resp = null;
        try {
            resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if(resp.statusCode()==200){
                return resp.body();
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
    public static Map<String,String> getLotAndAtr(HttpClient httpClient, ObjectMapper objectMapper, String name){
        String url = "https://geocoding-api.open-meteo.com/v1/search?name=%s&count=1&language=zh&countryCode=CN".
                formatted(name);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .GET()
                .build();
        try {
            HttpResponse<String> resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            log.info("===getLotAndAtr {}",resp.body());
            if(resp.statusCode()==200){
                JsonNode root = objectMapper.readTree(resp.body());
                JsonNode results = root.path("results");
                if(results.isEmpty()){
                    return null;
                }
                return objectMapper.convertValue(results.path(0),new TypeReference<Map<String,String>>(){});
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

}
