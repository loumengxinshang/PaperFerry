package lab.ns2;

import java.io.IOException;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;

public class TransportRulesTest {
    @Test public void byteRangesAreInclusiveAndClampToResource() throws Exception {
        assertArrayEquals(new long[]{0, 7}, LabServer.range("", 8));
        assertArrayEquals(new long[]{0, 0}, LabServer.range("bytes=0-0", 8));
        assertArrayEquals(new long[]{7, 7}, LabServer.range("bytes=7-", 8));
        assertArrayEquals(new long[]{5, 7}, LabServer.range("bytes=-3", 8));
        assertArrayEquals(new long[]{0, 7}, LabServer.range("bytes=-12", 8));
        assertArrayEquals(new long[]{4, 7}, LabServer.range("bytes=4-99", 8));
    }

    @Test public void invalidOrUnsatisfiableRangeIs416() {
        for (String value : new String[]{"bytes=-", "bytes=-0", "bytes=3-2", "bytes=8-",
                "bytes=0-1,3-4", "items=0-2", "bytes=9223372036854775808-"}) {
            assertEquals(value, 416, assertThrows(LabServer.Bad.class,
                    () -> LabServer.range(value, 8)).code);
        }
        assertEquals(416, assertThrows(LabServer.Bad.class, () -> LabServer.range("bytes=0-", 0)).code);
    }

    @Test public void onlyCanonicalLocalAddressesAreAcceptedWithoutDns() throws Exception {
        for (String ip : new String[]{"127.0.0.1", "10.0.0.1", "172.16.0.1", "172.31.255.254",
                "192.168.0.1", "169.254.1.1"}) {
            assertEquals(ip, Portal.ipv4(ip).getHostAddress());
        }
        for (String ip : new String[]{"", "localhost", "10.0.0.01", "10.0.0.256", " 10.0.0.1",
                "172.15.255.255", "172.32.0.0", "0.0.0.0", "::1"}) {
            assertThrows(ip, IOException.class, () -> Portal.ipv4(ip));
        }
    }

    @Test public void networkIdentityPreventsResumingOnAnotherInterface() {
        String ip = "192.168.1.1";
        ServicePlan plan = new ServicePlan(1024, true, ip, 65535, 0, 4, null);
        assertTrue(plan.valid());
        assertTrue(plan.identify(Collections.singletonMap(ip, "hotspot")));
        assertTrue(plan.matches(Collections.singletonMap(ip, "hotspot")));
        assertFalse(plan.identify(Collections.singletonMap(ip, "wifi")));
        assertFalse(plan.matches(Collections.singletonMap(ip, "wifi")));
        assertFalse(plan.matches(Collections.emptyMap()));
        for (int port : new int[]{1023, 8080, 65536}) {
            assertFalse(new ServicePlan(8080, true, ip, port, 0, 4, null).valid());
        }
        assertFalse(new ServicePlan(8080, true, null, 8888, 0, 4, null).valid());
        assertTrue(new ServicePlan(8080, false, null, 0, 0, 4, null).valid());
    }
}
