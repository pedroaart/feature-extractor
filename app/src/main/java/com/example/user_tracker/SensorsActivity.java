package com.example.user_tracker;


import android.os.Bundle;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import br.ufma.lsdi.cddl.CDDL;
import br.ufma.lsdi.cddl.message.Message;
import br.ufma.lsdi.cddl.pubsub.Publisher;
import br.ufma.lsdi.cddl.pubsub.PublisherFactory;
import br.ufma.lsdi.cddl.pubsub.Subscriber;
import br.ufma.lsdi.cddl.pubsub.SubscriberFactory;

/** Tem como objetivo mostrar à aplicação iniciando um determinado
 * sensor e enviando suas informações para um
 * Broker externo para serem consumidas por outras aplicações
 */
public class SensorsActivity extends AppCompatActivity {

    private Publisher publisher;

    private Subscriber subscriber;

    private TextView textViewMessage;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sensors);

        this.publisher = createPublisher();
        this.subscriber = createSubscriber();

        this.textViewMessage = findViewById(R.id.textViewShowMessage);

        Button buttonStartSensorLocation = findViewById(R.id.buttonStartSensorLocation);
        Button buttonStopSensorLocation = findViewById(R.id.buttonStopSensorLocation);

        buttonStartSensorLocation.setOnClickListener(view -> {
            CDDL.getInstance().startSensor("Location");
            subscribeByServiceName("Location");
        });

        buttonStopSensorLocation.setOnClickListener(view -> CDDL.getInstance().stopSensor("Location"));
    }

    private Publisher createPublisher() {
        Publisher publisher = PublisherFactory.createPublisher();
        publisher.addConnection(ConnectionExternalBroker.getConnection());
        return publisher;
    }

    private Subscriber createSubscriber() {
        Subscriber subscriber = SubscriberFactory.createSubscriber();
        subscriber.addConnection(CDDL.getInstance().getConnection());
        return subscriber;
    }

    public void subscribeByServiceName(String serviceName) {
        subscriber.subscribeServiceByName(serviceName);
        subscriber.setSubscriberListener(message -> {
            runOnUiThread(() -> setMessage(message));
            publisher.publish(message);
        });
    }

    public void setMessage(Message message) {
        String payload;
        if(message.getServiceName().contains("Location")) {
            Double lat = (Double) message.getServiceValue()[0];
            Double lon = (Double) message.getServiceValue()[1];
            payload = String.format("%s, %s", lat, lon);
        } else {
            payload = new String(message.getPayload());
        }

        this.textViewMessage.setText(String.format("%s\n%s", payload, this.textViewMessage.getText().toString()));
    }
}
