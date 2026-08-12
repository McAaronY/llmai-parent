package com.yangyun.app.tool;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

@Component
@Slf4j
public class WeatherTool implements ToolHandler {

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public WeatherTool(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .build();
    }

    @Override
    public String getFuncName() {
        return "queryWeather";
    }

    @Override
    public String execute(String argsJson) {
        try {
            Map<String, String> param = objectMapper.readValue(argsJson,  new TypeReference<Map<String, String>>() {});
            String city = param.get("city");
            Map<String,String> map = getLotAndAtr(city);

            assert map != null;
            if(!map.isEmpty()){
                return getWeatherApi(map.get("latitude"),map.get("longitude"));
            }

            return "没有找城市的天气";
        } catch (Exception e) {
            return "天气查询失败：" + e.getMessage();
        }
    }

    private String getWeatherApi(String lt,String lg){
        String  url = """
                 https://api.open-meteo.com/v1/forecast?latitude=%s&longitude=%s&timezone=auto&current=temperature_2m,relative_humidity_2m,apparent_temperature,wind_speed_10m,wind_direction_10m,wind_gusts_10m,pressure_msl,surface_pressure,precipitation,weather_code,cloud_cover,uv_index&hourly=temperature_2m,relative_humidity_2m,apparent_temperature,wind_speed_10m,wind_direction_10m,wind_gusts_10m,pressure_msl,precipitation,cloud_cover&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,wind_speed_10m_max,uv_index_max""".formatted(lt,lg);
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
   private Map<String,String> getLotAndAtr(String name){
       String url = "https://geocoding-api.open-meteo.com/v1/search?name=%s&count=1&language=zh&countryCode=CN".
               formatted(name);
       HttpRequest request = HttpRequest.newBuilder()
               .uri(URI.create(url))
               .GET()
               .build();
       try {
          HttpResponse<String> resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
           log.info("===response {}",resp.body());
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
}