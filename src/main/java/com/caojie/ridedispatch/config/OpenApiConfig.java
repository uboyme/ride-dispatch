package com.caojie.ridedispatch.config;

import com.caojie.ridedispatch.auth.CurrentUser;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    static {
        // CurrentUser 是从 token 解析出来的，不是请求参数，别让它出现在文档的参数列表里
        SpringDocUtils.getConfig().addRequestWrapperToIgnore(CurrentUser.class);
    }

    @Bean
    public OpenAPI rideDispatchOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("网约车派单系统 API")
                        .description("先调 /auth/guest 拿 token，点右上角 Authorize 填进去（不用写 Bearer）")
                        .version("v1"))
                .components(new Components().addSecuritySchemes("token",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer")))
                .addSecurityItem(new SecurityRequirement().addList("token"));
    }
}
