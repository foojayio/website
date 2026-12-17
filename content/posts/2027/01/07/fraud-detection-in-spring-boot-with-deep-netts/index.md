---
title: "Fraud or Just an Unusual Purchase? Fraud Detection in Spring Boot with Deep Netts"
date: "2027-01-07"
description: "Train and run a fraud detection neural network inside a Spring Boot application with Deep Netts, in pure Java and without a separate model server."
authors:
  - "zoran-sevarac"
image: "cover.jpg"
categories:
  - "AI"
  - "Deep Netts"
  - "Machine Learning"
  - "Spring"
related_posts:
  - "how-to-create-a-spring-boot-fraud-scoring-service"
canonical: "https://www.deepnetts.com/blog/fraud-detection-in-spring-boot/"
---

## The challenge of payment fraud detection

Every card payment presents a decision: should the transaction be approved, declined, or subjected to additional verification?

Approving a fraudulent transaction can result in financial losses and chargebacks, while declining a legitimate payment can negatively affect customer experience and merchant revenue. Finding the right balance between fraud prevention and payment acceptance is a central challenge in payment processing.

Traditional fraud detection systems rely heavily on predefined rules. A payment may be flagged because it exceeds a certain amount, originates from an unfamiliar location, or follows several unsuccessful payment attempts. While these rules remain valuable, individual transaction characteristics rarely provide enough context to distinguish fraudulent activity from legitimate customer behavior.

Machine learning complements rule-based systems by learning patterns from historical transaction data and evaluating multiple signals together.

In this article, we build, train, and integrate a fraud detection model directly into a Spring Boot application using [Deep Netts](https://www.deepnetts.com/), a deep learning library written in pure Java. All the code comes from an open-source reference implementation that you can run on your own machine in a few minutes.

## Understanding transaction behavior

Consider a customer who typically spends around €45 per transaction. A new payment arrives with the following characteristics:

| Transaction characteristic        | Value   |
|-----------------------------------|---------|
| Transaction amount                | €950    |
| Average customer transaction      | €45     |
| Time of transaction               | 3:00 AM |
| Distance from home                | 850 km  |
| Transactions in the last 24 hours | 11      |
| Failed payment attempts           | 3       |
| Payment channel                   | Online  |
| New device                        | Yes     |
| Foreign merchant                  | Yes     |

Individually, these characteristics do not necessarily indicate fraud. A customer may be travelling, purchasing an expensive product, or using a new device. Together, however, they provide a more complete picture of the transaction.

A machine learning model can learn relationships between these characteristics from labelled transaction data, producing a fraud score that reflects how closely a new payment resembles previously observed fraudulent patterns.

## Integrating machine learning into Spring Boot

A common way to add machine learning to an existing Java application is to deploy the model as a separate service: the application sends transaction data to a model-serving endpoint, waits for a prediction, and continues processing the payment. This offers flexibility and independent scaling, but it also adds infrastructure, network communication and deployment dependencies.

For applications already built on Java and Spring Boot, Deep Netts provides an alternative: training and running the model inside the application itself.

The fraud detection workflow consists of four stages:

1. **Transaction processing**: the Spring Boot application receives and validates transaction data.
2. **Feature engineering**: transaction characteristics are transformed into numerical model inputs.
3. **Model inference**: a Deep Netts neural network evaluates the transaction and generates a fraud score.
4. **Decision support**: the application compares the score against a configurable threshold.

The entire scoring process runs within the same JVM, without a separate model-serving application or the network calls it requires.

{{< gallery cols="1" >}}
architecture.jpg | Figure 1. In-process fraud detection architecture using Spring Boot and Deep Netts. | A transaction arrives at POST /api/fraud/predict. Inside the Spring Boot application it is validated, turned into nine preprocessed features and scored by a Deep Netts neural network with 9, 16 and 2 neurons, which uses a trained model file and stored preprocessing parameters. The application returns a JSON response with the fraud score and the fraud decision.
{{< /gallery >}}

## Building the fraud detection model

The reference implementation uses a feedforward neural network built with Deep Netts. The minimal version consists of nine input neurons, a hidden layer of 16 neurons, and two output neurons representing legitimate and fraudulent transactions.

### From transaction to numbers

Before reaching the network, each transaction is turned into nine numbers. A single encoder class does this for training, evaluation and prediction alike, so the inputs always arrive in the same order and on the same scale:

```java
public Tensor1D encodeToTensor(Transaction t) {
    return new Tensor1D(
            log(t.amount()),
            log(t.customerAvgAmount()),
            t.hourOfDay(),
            log(t.distanceFromHomeKm()),
            t.transactionsLast24h(),
            t.failedAttemptsLast24h(),
            t.online() ? 1 : 0,
            t.newDevice() ? 1 : 0,
            t.foreign() ? 1 : 0);
}

private static float log(double value) {
    return (float) Math.log1p(value);   // log(1 + x)
}
```

Monetary values and distances go through a logarithmic transformation, and the yes/no flags become 0 or 1. The log scale is there for a practical reason. Amounts range from cents to thousands of euros, and a neural network extrapolates poorly to values far outside its training data. With raw amounts, the suspicious payment above was scored as *legitimate* once its amount was raised to €100,000. On the log scale, even extreme amounts stay close to values the network has already seen.

### Training the network

The neural network is defined and trained entirely in Java:

```java
// give every input a mean of 0 and a standard deviation of 1, measured on the training data only
Standardizer scaler = new Standardizer(trainingSet);
scaler.apply(trainingSet);

FeedForwardNetwork network = FeedForwardNetwork.builder()
        .addInputLayer(9)
        .addFullyConnectedLayer(16, ActivationType.RELU)
        .addOutputLayer(2, ActivationType.SOFTMAX)
        .lossFunction(LossType.CROSS_ENTROPY)
        .randomSeed(42)
        .build();

network.getTrainer()
        .setOptimizer(OptimizerType.ADAM)
        .setLearningRate(0.001f)
        .setMaxEpochs(30);

network.train(trainingSet);

// store the scaling in the network, so the saved model applies it to every prediction
network.setNormalizer(scaler);
FileIO.writeToFile(network, "model/fraud-model.dnet");
```

The two outputs, legitimate and fraud, sum to 1 thanks to the softmax layer, and the fraud output becomes the fraud score. Because the standardizer is stored inside the network, the saved file contains everything needed to score a new transaction exactly the way the training data was prepared. On later starts, the application loads this file instead of training again.

### Exposing the model through REST

The model is then exposed through a standard Spring Boot REST controller:

```java
@RestController
@RequestMapping("/api/fraud")
public class FraudController {

    private final FraudModel model;

    public FraudController(FraudModel model) {
        this.model = model;
    }

    @PostMapping("/predict")
    public FraudPrediction predict(@Valid @RequestBody Transaction transaction) {
        return model.predict(transaction);
    }
}
```

`Transaction` is a record with Bean Validation constraints, so a negative amount or an hour of 25 is rejected with a `400 Bad Request` before it reaches the model. For the application, generating a fraud prediction becomes a local method call.

{{< tip >}}
A Deep Netts network keeps intermediate results in its layers while it computes a prediction. The reference implementation therefore makes its scoring method `synchronized`, so concurrent requests never share that state.
{{< /tip >}}

## From fraud scores to business decisions

Returning to our example of the €950 transaction, the model produces the following response:

```json
{
  "fraudScore": 0.9999899864196777,
  "fraud": true
}
```

The high score indicates that the transaction exhibits patterns associated with fraudulent activity in the training data. The Boolean output indicates that the configured fraud threshold has been exceeded, rather than confirming that fraud has occurred.

The threshold is a single line of configuration in `application.properties`:

```properties
# Fraud score at or above which a transaction is flagged
fraud.threshold=0.5
```

Choosing its value is a business decision, not a technical one. Fraud is rare, so accuracy says very little: in the example data, a model that never flags anything is 97% accurate and catches no fraud at all. What matters is the trade-off between catching fraud and raising false alarms. The extended version of the reference implementation measured that trade-off on synthetic data, per 10,000 transactions with a 3% fraud rate:

| Threshold | Alerts | Fraud found | Precision |
|-----------|-------:|------------:|----------:|
| 0.5       |    221 |         210 |      0.95 |
| 0.1       |    311 |         228 |      0.74 |
| 0.02      |    587 |         242 |      0.41 |

Lowering the threshold from 0.5 to 0.02 finds 32 more fraud cases at the cost of 366 more alerts. Whether that is worth it depends on what a missed fraud and a manual review cost your organization.

Depending on its risk policies, an organization can use the prediction to trigger additional authentication, manual review, or an automatic decline. Model predictions then complement existing fraud prevention mechanisms, while the business keeps control over its decisions.

## Try it yourself

The reference implementation needs JDK 25 and Maven 3.9 or later. Clone the [spring-boot-fraud-detection repository](https://github.com/deepnetts/spring-boot-fraud-detection) and start the minimal example:

```bash
cd minimal
mvn spring-boot:run
```

On the first start, the application trains the network in a few seconds, saves it, and logs an evaluation on test transactions it has never seen. Then score the transaction from our example:

```bash
curl -H "Content-Type: application/json" \
     -d '{"amount": 950, "customerAvgAmount": 45, "hourOfDay": 3, "distanceFromHomeKm": 850, "transactionsLast24h": 11, "failedAttemptsLast24h": 3, "online": true, "newDevice": true, "foreign": true}' \
     http://localhost:8080/api/fraud/predict
```

The `requests.http` file in the project contains more requests, including an ordinary grocery payment and invalid input, which you can run directly from IntelliJ IDEA or VS Code.

## Beyond the initial model

Building a fraud detection model is only one part of developing a machine learning-enabled payment application. As transaction patterns evolve, organizations also need to evaluate model performance, monitor predictions against confirmed outcomes, and update models when necessary.

The Deep Netts reference implementation comes in two versions:

- **Minimal implementation**: a compact introduction to Java-native machine learning, covering transaction preprocessing, neural network training, model persistence, evaluation, and real-time inference through a Spring Boot REST API.
- **Extended implementation**: a more comprehensive example of the machine learning lifecycle, with 27 features derived from 16 transaction fields, custom dataset support, model evaluation and threshold selection, model versioning and replacement, performance monitoring with confirmed outcome tracking, and scheduled or on-demand retraining.

Both are designed as starting points that developers can adapt to their own transaction data, application architecture, and business requirements.

{{< note >}}
The examples use synthetic transaction data and are intended for demonstration purposes. Production deployment requires validation on representative data, appropriate security controls, and operational testing. The model's fraud scores should not be interpreted as calibrated probabilities: a score of 0.8 does not mean an 80% chance of fraud.
{{< /note >}}

## Java-native machine learning for payment applications

Fraud detection is one example of how machine learning can enhance existing Java applications without introducing a separate model-serving infrastructure.

With Deep Netts, developers can build, train, evaluate, and deploy machine learning models within the same technology stack, build tools, and tests they already use for their business applications.

The complete reference implementation, including both the minimal and extended versions, is available in the [spring-boot-fraud-detection repository on GitHub](https://github.com/deepnetts/spring-boot-fraud-detection). For a step-by-step tutorial that builds a fraud scoring service from scratch, see [How to Create a Spring Boot Fraud Scoring Service](https://foojay.io/today/how-to-create-a-spring-boot-fraud-scoring-service/).
