import logging
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from functools import partial

import pika
from pika.exceptions import AMQPConnectionError, ChannelClosedByBroker, ConnectionWrongStateError

from builder import BuildJob, build_and_deploy
from config import Config
from control_plane import report_status
from job_logs import JobLogs

logger = logging.getLogger(__name__)


def _acknowledge(channel, delivery_tag):
    if channel.is_open:
        channel.basic_ack(delivery_tag=delivery_tag)


def _process_job(connection, channel, delivery_tag, body, config):
    try:
        job = BuildJob.from_message(body)
    except (ValueError, RecursionError) as exc:
        logger.warning("Rejected malformed build job (delivery %s): %s", delivery_tag, exc)
    else:
        failure_message = None
        with JobLogs(config.control_plane_url, job.deployment_id, config.internal_service_token) as logs:
            try:
                build_and_deploy(job, config, logs)
            except Exception as exc:
                detail = logs.redact_text(str(exc))
                summary = " ".join(detail.split()) or type(exc).__name__
                failure_message = logs.redact_text(summary)[:500]
                logs.write(f"Deployment {job.deployment_id} for {job.project_name} failed: {failure_message}")
        if failure_message is not None:
            report_status(
                config.control_plane_url,
                job.deployment_id,
                config.internal_service_token,
                "FAILED",
                error_message=failure_message,
            )

    try:
        connection.add_callback_threadsafe(partial(_acknowledge, channel, delivery_tag))
    except ConnectionWrongStateError:
        logger.warning("Connection closed before ack for delivery %s. RabbitMQ can redeliver it.", delivery_tag)


def consume(config: Config) -> None:
    parameters = pika.ConnectionParameters(
        host=config.rabbitmq_host,
        port=config.rabbitmq_port,
        virtual_host=config.rabbitmq_vhost,
        credentials=pika.PlainCredentials(config.rabbitmq_user, config.rabbitmq_pass),
    )
    while True:
        try:
            # Keep Pika's I/O thread available for heartbeats during Git and Docker operations.
            with ThreadPoolExecutor(max_workers=1) as executor, pika.BlockingConnection(parameters) as connection:
                channel = connection.channel()
                channel.queue_declare(queue=config.queue_name, durable=True)
                channel.basic_qos(prefetch_count=1)

                def on_message(channel, method, _properties, body):
                    executor.submit(_process_job, connection, channel, method.delivery_tag, body, config)

                channel.basic_consume(queue=config.queue_name, on_message_callback=on_message, auto_ack=False)
                logger.info("Waiting for jobs on %s", config.queue_name)
                channel.start_consuming()
                logger.warning("RabbitMQ consumer ended. Reconnecting in 5 seconds.")
        except AMQPConnectionError as exc:
            logger.warning("RabbitMQ connection failed (%s). Retrying in 5 seconds.", type(exc).__name__)
        time.sleep(5)


def main() -> int:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s", stream=sys.stdout)
    logging.getLogger("pika").setLevel(logging.WARNING)
    try:
        config = Config.from_env()
        consume(config)
    except KeyboardInterrupt:
        logger.info("Worker stopped")
    except (ValueError, ChannelClosedByBroker) as exc:
        logger.error("Worker startup failed: %s", exc)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
