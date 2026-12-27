"""Forward only local USB test traffic to the Xiaomi booking server."""
import asyncio

async def relay(reader, writer):
    try:
        while data := await reader.read(65536):
            writer.write(data)
            await writer.drain()
    except ConnectionError:
        pass
    finally:
        writer.close()

async def connect(reader, writer):
    try:
        upstream, dest = await asyncio.wait_for(asyncio.open_connection("192.168.1.53", 8080), 5)
    except OSError:
        writer.close()
        return
    await asyncio.gather(relay(reader, dest), relay(upstream, writer))

async def main():
    async with await asyncio.start_server(connect, "127.0.0.1", 18080) as server:
        await server.serve_forever()

asyncio.run(main())
