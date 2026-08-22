"""CFC v5 — Schemas"""
from typing import Optional, List
from pydantic import BaseModel, Field
class Message(BaseModel):
    role: str; content: str
class ChatReq(BaseModel):
    messages: List[Message]
    model: str = "@cf/moonshotai/kimi-k2.5"
    temperature: float = Field(default=0.7, ge=0.0, le=2.0)
    system: Optional[str] = None
    max_tokens: Optional[int] = None
    stream: bool = True
class TestReq(BaseModel):
    test_type: str = "health"
    count: int = 1
