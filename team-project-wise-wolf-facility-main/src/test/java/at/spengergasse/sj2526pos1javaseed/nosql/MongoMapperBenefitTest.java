package at.spengergasse.sj2526pos1javaseed.nosql;

import at.spengergasse.sj2526pos1javaseed.nosql.model.CustomerDocument;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.bson.Document;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * zeigt, warum der mongodbsyncdriver + jackson objectmapper sinnvoll ist:
 * roh aus bson kommen unhandliche typen (epoch-zahlen, strings, document-objekte),
 * der mapper hebt sie auf saubere java typen (localdate, localdatetime, bigdecimal, long).
 *
 * szenario: 4 "gleiche" kunden, 3x normales format, 1x seltsam
 * (datum als epoch-millis, betrag als string, _id als string) ->
 * alle 4 kommen identisch und typisiert an.
 */
class MongoMapperBenefitTest {

    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .findAndRegisterModules();

    private static final LocalDateTime ORDER_DATE = LocalDateTime.of(2021, 3, 1, 10, 0);

    private String docJson(int nr, String idJson, String orderDateJson, String amountJson) {
        return """
                {
                  "_id": %s,
                  "nickname": "mapper.demo.%d",
                  "email": "mapper.demo.%d@example.com",
                  "firstName": "Mapper",
                  "lastName": "Demo%d",
                  "permission": "Customer",
                  "address": {"street": "Testweg 1", "city": "Wien", "zipCode": "1010", "country": "Austria"},
                  "billingInformation": [],
                  "orderPlacements": [{
                    "order": {
                      "orderId": 7,
                      "orderDate": %s,
                      "totalAmount": %s,
                      "store": {"storeId": 3, "phoneNumber": "+43 1 55500003", "films": [], "series": []}
                    },
                    "orderDate": "2021-03-01",
                    "orderReturnDate": "2021-03-15",
                    "actualReturnDate": "2021-03-10"
                  }]
                }
                """.formatted(idJson, nr, nr, nr, orderDateJson, amountJson);
    }

    /** 3 normale datensätze + 1 mit "schlimmen" bson-typen */
    private List<Document> bsonDocs() {
        return List.of(
                Document.parse(docJson(1, "41", "\"2021-03-01T10:00:00\"", "19.99")),
                Document.parse(docJson(2, "42", "\"2021-03-01T10:00:00\"", "19.99")),
                Document.parse(docJson(3, "43", "\"2021-03-01T10:00:00\"", "19.99")),
                // seltsam: datum als jackson-array-format, betrag als string, _id als string
                Document.parse(docJson(4, "\"44\"", "[2021,3,1,10,0]", "\"19.99\"")));
    }

    @Test
    void rawBsonShowsTheProblem() {
        List<Document> docs = bsonDocs();
        Document weird = docs.get(3);

        // roh gegriffen ist alles ein unhandlicher BSON-Typ:
        // _id -> String statt Long, orderDate -> List (array) statt LocalDateTime,
        // totalAmount -> String statt BigDecimal, datum im placement -> String
        assertThat(weird.get("_id")).isEqualTo("44");
        Document placement = ((List<Document>) weird.get("orderPlacements")).get(0);
        Document order = placement.get("order", Document.class);
        assertThat(order.get("orderDate")).isInstanceOf(List.class);
        assertThat(order.get("totalAmount")).isInstanceOf(String.class);
        assertThat(placement.get("orderDate")).isInstanceOf(String.class);
    }

    @Test
    void mapperDeliversCleanTypesForAllFour() throws Exception {
        List<CustomerDocument> mapped = bsonDocs().stream()
                .map(bson -> {
                    try {
                        // genau der pfad aus MongoCustomerRepository.toDocumentModel
                        return objectMapper.readValue(bson.toJson(), CustomerDocument.class);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                })
                .toList();

        assertThat(mapped).hasSize(4);
        for (CustomerDocument doc : mapped) {
            var placement = doc.orderPlacements().get(0);
            // LocalDateTime: iso-string UND epoch-millis kommen gleich an
            assertThat(placement.order().orderDate()).isEqualTo(ORDER_DATE);
            // BigDecimal: zahl UND string kommen gleich an
            assertThat(placement.order().totalAmount()).isEqualByComparingTo("19.99");
            // LocalDate: date-only feld
            assertThat(placement.orderDate()).isEqualTo(LocalDate.of(2021, 3, 1));
        }
        // _id: "44" (string) wurde auf long gehoben
        assertThat(mapped.get(3).id()).isEqualTo(44L);
    }
}
