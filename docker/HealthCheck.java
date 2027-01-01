import java.net.HttpURLConnection;
import java.net.URI;

/** Actuator probe for the shell-free runtime. */
public final class HealthCheck {
    public static void main(String[] args) throws Exception {
        var url = URI.create("http://127.0.0.1:8080/actuator/health").toURL();
        var connection = (HttpURLConnection) url.openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(1000);
        connection.setReadTimeout(3000);
        int status = connection.getResponseCode();
        connection.disconnect();
        if (status != 200) throw new IllegalStateException("Actuator status " + status);
    }
}
