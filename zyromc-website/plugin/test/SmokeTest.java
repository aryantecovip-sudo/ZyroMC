import in.zyromc.delivery.Json;
import in.zyromc.delivery.ZyroDelivery;
import java.util.List;
import java.util.Map;

public class SmokeTest {
    public static void main(String[] a) throws Exception {
        String sample = "{\"orders\":[{\"order_id\":\"fg_A1B2C3D4\",\"ign\":\"Aryanteco\",\"item\":\"diamond\"," +
            "\"qty\":1,\"key\":\"diamond\",\"command\":\"lp user Aryanteco parent add diamond\"," +
            "\"utr\":\"420987654321\",\"amount\":1500},{\"order_id\":\"fg_X2\",\"ign\":\"Nova_Builds\"," +
            "\"item\":\"partykey\",\"qty\":3,\"command\":\"crate key give Nova_Builds party 3\",\"amount\":300}]}";
        Object root = Json.parse(sample);
        List<Object> orders = Json.arr(Json.obj(root).get("orders"));
        System.out.println("orders parsed: " + orders.size());
        Map<String, Object> o1 = Json.obj(orders.get(0));
        System.out.println("first: " + Json.str(o1.get("order_id")) + " / " + Json.str(o1.get("command"))
                + " / amount " + Json.num(o1.get("amount")));
        Map<String, Object> o2 = Json.obj(orders.get(1));
        System.out.println("second qty: " + Json.num(o2.get("qty")));

        String esc = "{\"a\":\"line\\nquote\\\"tab\\t\",\"n\":-12.5,\"t\":true,\"nil\":null,\"e\":[]}";
        Map<String, Object> m = Json.obj(Json.parse(esc));
        System.out.println("escaped: [" + Json.str(m.get("a")) + "] n=" + Json.num(m.get("n"))
                + " t=" + m.get("t") + " nil=" + m.get("nil") + " empty=" + Json.arr(m.get("e")).size());

        String[] allow = {"lp user Aryanteco parent add diamond", "lp user x_y.z parent add zyroplus",
                          "eco give Aryanteco 800", "crate key give Nova_Builds party 10"};
        String[] deny = {"lp user Aryanteco parent add owner", "op Aryanteco", "stop",
                         "eco give Aryanteco 999999999", "crate key give Aryanteco party 99",
                         "lp user Aryanteco parent add diamond; op Aryanteco",
                         "lp user A parent add gold", "eco give Aryanteco 800 && op X",
                         "lp user Aryanteco parent remove gold", "say hello"};
        int bad = 0;
        for (String c : allow) if (!ZyroDelivery.isAllowedForTest(c)) { System.out.println("FAIL should allow: " + c); bad++; }
        for (String c : deny) if (ZyroDelivery.isAllowedForTest(c)) { System.out.println("FAIL should deny: " + c); bad++; }
        System.out.println("whitelist cases: " + (allow.length + deny.length) + ", failures: " + bad);
        System.out.println(bad == 0 ? "ALL PASS" : "FAILURES");
    }
}
