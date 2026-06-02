# Amazon SQS — Producer & Consumer with Spring Boot

A hands-on practice project to understand how AWS SQS works with Spring Boot.
Two services — one sends messages, one listens and logs them.

---

## What we built

```
Producer Service (port 8080)
    ├── POST /api/send           → sends message to order-queue
    └── POST /api/send-to-dlq   → sends message directly to order-queue-dlq

Consumer Service (port 8081)
    ├── Listener on order-queue     → logs received message to console
    └── Listener on order-queue-dlq → logs DLQ message to console
```

---

## Queues created on AWS

| Queue | Type | Purpose |
|---|---|---|
| `order-queue` | Standard | Main queue where producer sends messages |
| `order-queue-dlq` | Standard | Dead-letter queue — holds failed/unprocessable messages |

The two queues are linked — if a message in `order-queue` fails to be processed **3 times**, AWS automatically moves it to `order-queue-dlq`. This is called the **redrive policy**.

---

## Prerequisites

- Java 21
- Maven
- AWS CLI installed and configured
- An AWS account with an IAM user that has SQS permissions

---

## AWS credentials setup

### Why we don't hardcode credentials

Never put your `accessKey` and `secretKey` directly in `application.yml` or any config file. If you push that to GitHub, your AWS account is compromised within minutes — bots scan public repos constantly for exposed keys.

### The right way — AWS CLI profile

AWS CLI stores your credentials locally in a file on your machine at `~/.aws/credentials`. Spring Boot reads from there automatically — you don't write a single credential in your code.

```bash
aws configure
```

It will ask you four things:

```
AWS Access Key ID:      → your access key
AWS Secret Access Key:  → your secret key
Default region name:    → ap-south-1
Default output format:  → json
```

After this, your `~/.aws/credentials` file looks like:

```ini
[default]
aws_access_key_id = AKIA...
aws_secret_access_key = xxxxxx
```

### How Spring Boot picks this up automatically

Spring Cloud AWS uses something called the **Default Credential Provider Chain**. When your app starts, it checks multiple places for credentials in this order:

```
1. Java system properties           (e.g. -Daws.accessKeyId=...)
2. Environment variables            (AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY)
3. ~/.aws/credentials file      ✅  ← this is what aws configure sets up
4. IAM role on EC2/ECS/Lambda       (used in production, zero config needed)
```

It stops at the first match. Since we ran `aws configure`, option 3 kicks in. Your `application.yml` only needs the region — nothing else:

```yaml
spring:
  cloud:
    aws:
      region:
        static: ap-south-1
```

On production (EC2 or ECS), you'd attach an IAM role to the instance instead. The SDK picks it up from option 4 automatically — no credentials file, no environment variables, nothing. That's the cleanest setup.

---

## IAM policy attached to the user

The IAM user `sqs-local-dev` has this policy attached:

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Sid": "AllowSQSAccess",
      "Effect": "Allow",
      "Action": [
        "sqs:CreateQueue",
        "sqs:DeleteQueue",
        "sqs:SendMessage",
        "sqs:ReceiveMessage",
        "sqs:DeleteMessage",
        "sqs:GetQueueUrl",
        "sqs:GetQueueAttributes",
        "sqs:SetQueueAttributes",
        "sqs:ChangeMessageVisibility",
        "sqs:ListQueues"
      ],
      "Resource": "*"
    }
  ]
}
```

`Resource: "*"` is used here because `CreateQueue` and `ListQueues` don't operate on a specific queue ARN — the queue doesn't exist yet when you're creating it. For a stricter setup in production, you'd scope the send/receive/delete actions down to specific queue ARNs.

---

## Running the services

```bash
# Terminal 1 — start producer on port 8080
cd producerService
mvn spring-boot:run -DskipTests

# Terminal 2 — start consumer on port 8081
cd consumerService
mvn spring-boot:run -DskipTests
```

Both services need to be running at the same time to test the full flow.

---

## API endpoints

### Send a message to the main queue

```bash
curl -X POST http://localhost:8080/api/send \
  -H "Content-Type: application/json" \
  -d '"Hello from Arvind!"'
```

Expected response:
```
Message sent to main queue: "Hello from Arvind!"
```

Expected log in consumer terminal:
```
=== [MAIN QUEUE] Message received ===
Content: "Hello from Arvind!"
=====================================
```

---

### Send a message directly to DLQ

```bash
curl -X POST http://localhost:8080/api/send-to-dlq \
  -H "Content-Type: application/json" \
  -d '"This message failed processing"'
```

Expected response:
```
Message sent directly to DLQ: "This message failed processing"
```

Expected log in consumer terminal:
```
!!! [DLQ] Dead-letter message received !!!
Content: "This message failed processing"
Action needed: investigate why this message failed
!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!
```

---

## Verifying queues from AWS CLI

```bash
# Check that both queues exist and get their URLs
aws sqs get-queue-url --queue-name order-queue --region ap-south-1
aws sqs get-queue-url --queue-name order-queue-dlq --region ap-south-1

# Check approximate number of messages sitting in a queue right now
aws sqs get-queue-attributes \
  --queue-url https://sqs.ap-south-1.amazonaws.com/YOUR_ACCOUNT_ID/order-queue \
  --attribute-names ApproximateNumberOfMessages \
  --region ap-south-1
```

---

## Viewing messages in AWS Console

1. Go to **AWS Console → SQS → Queues → order-queue**
2. Click **"Send and receive messages"** (top right)
3. Scroll down to **"Receive messages"** section
4. Click **"Poll for messages"**

One thing to keep in mind — if the consumer service is running, it will pick up messages almost immediately, so the queue may look empty by the time you poll from the console. To see a message sitting in the queue, stop the consumer first, send a message via the API, then poll from the console.

---

## How the DLQ actually gets triggered in real life

In this project we have a `/api/send-to-dlq` endpoint that sends directly to the DLQ — that's just for practice and testing.

In a real system, the DLQ gets triggered automatically by SQS when a message fails processing. Here's the flow:

```
1. Producer sends a message to order-queue
2. Consumer receives it and throws an exception while processing
3. SQS makes the message visible again after the visibility timeout
4. Consumer picks it up again — fails again
5. This repeats until the "Maximum receives" count is hit (we set it to 3)
6. On the 3rd failure, SQS automatically moves it to order-queue-dlq
7. The DLQ listener picks it up and logs it
```

This is why the DLQ listener in production would typically send an alert or notification — a message landing there means something needs human attention.

---

## How SqsTemplate sends messages

`SqsTemplate` is the Spring Cloud AWS abstraction over the raw AWS SDK. Under the hood it:

1. Calls `sqs:GetQueueUrl` to resolve the queue name to a full URL
2. Calls `sqs:SendMessage` with your message body serialized as a string
3. Returns the message ID on success

You just pass the queue name — the library handles the URL resolution and AWS API calls.

---

## How @SqsListener works

`@SqsListener` tells Spring to start a background polling thread when the app boots up. That thread keeps calling `sqs:ReceiveMessage` on the queue. When a message arrives:

1. Spring calls your annotated method with the message body
2. If the method returns normally (no exception), Spring automatically calls `sqs:DeleteMessage` — the message is gone from the queue
3. If the method throws an exception, Spring does NOT delete the message — SQS makes it visible again after the visibility timeout, and it gets retried

This is why you should never silently swallow exceptions in a listener method if you want the retry/DLQ mechanism to work.

---

## Common issues and fixes

**`sqs:CreateQueue` not authorized**
Your IAM user is missing the `sqs:CreateQueue` permission. Add it to the policy attached to your user.

**App crashes on startup with AWS error**
Usually means credentials are not configured. Run `aws configure list` to verify they're set, and `aws sts get-caller-identity` to confirm they're valid.

**Consumer not receiving messages**
Check that `Receive message wait time` on your queue is set to 20 seconds (long polling). With 0 seconds (short polling), the listener may miss messages or make too many empty API calls.

**`spring-cloud-aws` version conflict**
`spring-cloud-aws 3.x` works with Spring Boot `3.x` only. If you're on Spring Boot 4.x, use `spring-cloud-aws 4.x` (when available) or downgrade Spring Boot to `3.3.x`.

---

## Tech stack

| Technology | Version | Purpose |
|---|---|---|
| Java | 21 | Language |
| Spring Boot | 3.3.5 | Application framework |
| Spring Cloud AWS | 3.1.1 | AWS integration for Spring |
| AWS SQS | — | Message queue service |
| Maven | 3.x | Build tool |