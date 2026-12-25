# 專案規範 (Spring Boot)
- 分層: controller -> service -> repository；controller 不寫商業邏輯
- API 進出使用 DTO，不直接回傳 Entity；輸入用 Bean Validation
- 例外統一由 @RestControllerAdvice 處理
- 建構子注入；@Transactional 放在 service
- 測試: JUnit 5 + Mockito；Web 層用 @WebMvcTest，資料層用 @DataJpaTest
- 建置與測試指令: ./mvnw test   (Gradle 專案改為 ./gradlew test)
- 不可修改正式環境設定與密鑰；DB schema 變更需先經人工同意
